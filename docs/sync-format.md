# Pik sync format (version 1)

Pik devices (the Android app, later the web app) sync through one hidden folder of the user's Google Drive: the
`appDataFolder` (OAuth scope `https://www.googleapis.com/auth/drive.appdata`). The folder is flat. Everything in it
except `pik-sync.json` is encrypted with a key that is derived from a passphrase and never leaves the devices.
Reference implementation: `shared/src/commonMain/kotlin/com/pik/app/sync` (format, merge, engine) and
`shared/src/jvmMain/.../JvmSyncCrypto.kt` (crypto). The web app has to produce and read exactly the same bytes.

## Files

| Name | Content | Encrypted |
| --- | --- | --- |
| `pik-sync.json` | key derivation parameters and a key check value | no |
| `chg_<deviceId>_<seq>.bin` | the records one device changed since its previous file | yes |
| `snapshot.bin` | the full state and which change files it contains | yes |

`<deviceId>` is the random UUID of an installation (`PikPreferences.deviceId()`, lower case, hyphens, no
underscore). `<seq>` is a decimal integer starting at 1 that only grows per device. A change file is never modified
after it was written. Names are unique in the folder (Drive allows duplicates: when there are several files with a
name, use the newest).

## pik-sync.json

```json
{
  "formatVersion": 1,
  "kdf": "PBKDF2-HMAC-SHA256",
  "iterations": 600000,
  "salt": "<base64, 16 random bytes>",
  "cipher": "AES-256-GCM",
  "keyCheck": "<base64 of an encrypted file (see below)>"
}
```

Readers accept `iterations` from 100000 to 10000000, refuse unknown `kdf` / `cipher` values and a `formatVersion`
above 1. Base64 is the standard alphabet with padding.

## Key

`key = PBKDF2-HMAC-SHA256(password = UTF-8 bytes of the passphrase as typed, salt, iterations, 32 bytes)`.
No Unicode normalisation, no trimming. In WebCrypto: `importKey("raw", utf8, "PBKDF2")` then
`deriveBits({name:"PBKDF2", hash:"SHA-256", salt, iterations}, k, 256)`.

`keyCheck` is a file (container below, **not** gzipped) whose plaintext is the ASCII text `pik-sync-key-check-v1`.
After deriving the key, decrypt `keyCheck`; if the tag fails or the text differs, the passphrase is wrong. The salt is
chosen once when sync is set up; the passphrase cannot be changed afterwards (turn sync off, delete the synced data,
set it up again).

## Encrypted file container

```
offset 0   4 bytes   magic "PIK1" (0x50 0x49 0x4B 0x31)
offset 4  12 bytes   nonce, random for every file
offset 16  n bytes   AES-256-GCM ciphertext followed by the 16 byte tag (128 bit tag, no associated data)
```

The plaintext is UTF-8 JSON, normally gzip compressed first. Readers detect gzip by the first two plaintext bytes
`1f 8b` (a JSON document starts with `{`), so both forms are accepted. Writers should gzip (`CompressionStream` in
the browser).

## Payloads

Common rules: JSON, integers only (money is integer cents, timestamps are epoch milliseconds, all below 2^53),
unknown top-level keys and unknown tables are ignored, a `formatVersion` above 1 must be refused.

### Change file (`kind: "changes"`)

```json
{
  "formatVersion": 1,
  "kind": "changes",
  "deviceId": "6f1c...",
  "seq": 7,
  "createdAt": 1767225600000,
  "records": [ <record>, ... ]
}
```

### Snapshot (`kind: "snapshot"`)

```json
{
  "formatVersion": 1,
  "kind": "snapshot",
  "deviceId": "6f1c...",
  "createdAt": 1767225600000,
  "seqs": { "<deviceId>": <highest seq of that device included>, ... },
  "records": [ <record>, ... ]
}
```

`records` is every record of every table including tombstones. `seqs[d] = n` means that the snapshot contains
everything that change files `chg_d_1` ... `chg_d_n` contained.

### Record

```json
{
  "table": "transactions",
  "uuid": "b4a1...",
  "updatedAt": 1767225600123,
  "deviceId": "6f1c...",
  "deleted": false,
  "fields": { ... }
}
```

`uuid` identifies the record on every device. `updatedAt` and `deviceId` are those of the last change (they are
written by the device that made the change and are never restamped when a record is merged). `deleted: true` is a
tombstone (the fields are kept). Foreign keys are the **uuids** of the referenced records, in fields named
`<something>Uuid`, `null` when empty. A `null` is written explicitly (the key is present).

## Tables and fields

Tables are listed in the order in which they must be applied (parents first).

| table | fields (`->` marks a reference) |
| --- | --- |
| `accounts` | `name`, `type` (CASH, BANK), `startingBalanceCents`, `archived`, `sortOrder`, `createdAt` |
| `categories` | `name`, `kind` (EXPENSE, INCOME), `colorKey`, `iconKey`, `archived`, `sortOrder` |
| `debts` | `name`, `startingBalanceCents`, `originalAmountCents`?, `aprBasisPoints`, `minPaymentCents`, `dueDay`, `archived`, `sortOrder`, `createdAt`, `taegBasisPoints`?, `type`, `totalInstallments`?, `installmentsPaidBefore`? |
| `debt_entries` | `debtUuid` -> debts, `type` (INTEREST, FEE, ADJUSTMENT), `amountCents`, `date`, `note`, `createdAt` |
| `budgets` | `categoryUuid`? -> categories (null = overall budget), `limitCents`, `startPeriod` (`yyyy-MM`), `createdAt` |
| `recurring_rules` | `name`, `kind`, `transactionType`, `amountCents`, `accountUuid` -> accounts, `categoryUuid`? -> categories, `debtUuid`? -> debts, `note`, `startDate`, `intervalCount`, `intervalUnit`, `dayOfMonth`?, `endDate`?, `maxOccurrences`?, `occurrencesDone`, `nextDueDate`, `remindDayBefore`, `active`, `createdAt` |
| `transactions` | `type`, `amountCents`, `date`, `accountUuid` -> accounts, `toAccountUuid`? -> accounts, `categoryUuid`? -> categories, `note`, `debtUuid`? -> debts, `recurringUuid`? -> recurring_rules (soft), `createdAt` |
| `import_items` | `source`, `sourceKey`, `accountUuid`? -> accounts, `direction`, `amountCents`, `merchant`, `date`, `rawText`, `status`, `suggestion`, `transferAccountUuid`? / `suggestedCategoryUuid`? / `transactionUuid`? (soft references), `restored`, `createdAt` |
| `merchant_rules` | `merchantKey`, `categoryUuid` -> categories |

`?` = may be `null`. Dates (`date`, `startDate`, `endDate`, `nextDueDate`) are ISO `yyyy-MM-dd`. Enum values are the
names used by the Android app (`com.pik.app.domain`), upper case. A **soft** reference that is unknown on the
receiving device is replaced by `null`; every other reference is a **hard** one (see below). App settings and
preferences are not synced.

## Merge rule

For one `(table, uuid)`: the incoming record replaces the local one if `incoming.updatedAt > local.updatedAt`, or
`updatedAt` is equal and `incoming.deviceId > local.deviceId` (plain string comparison). Equal in both: nothing to do.
The result is the same whatever the order in which records arrive. When several incoming records have the same
uuid, the winner among them is chosen with the same rule first.

Natural keys: a record without a local record of the same uuid may still collide with a local record that has the
same natural key and another uuid: `merchant_rules.merchantKey`, `import_items.sourceKey`, `budgets` (category and
`startPeriod`, a null category counts as one value). Apply the rule above between the two. If the incoming one wins, it
overwrites the local row **and its uuid is adopted**; if it loses it is dropped.

Parents: apply records table by table in the order above. If a hard reference points to a record that is unknown on
this device, keep the record aside (pending) and try again after the next pull. If it points to a record that exists
but is deleted, and the incoming record is not a tombstone, undelete the parent (`deleted = false`, `updatedAt` =
now, `deviceId` = this device) so that it is pushed as a local change.

## Duplicates (natural key merge)

Two installs can create the same account or category with different uuids (reinstall then join, two phones that
both had data before sync existed, an old backup restored). After applying the pulled records, **every device runs
the same pure function over all its records** (`SyncDedupe`, shared module), so all converge without coordination:

- Group the **live** records. Accounts: same `type` and same `name`. Categories: same `kind` and same `name`. Names
  compare trimmed, inner whitespace collapsed, case insensitive. Categories have no parent.
- Canonical record of a group = smallest `uuid` (plain string compare). The others become tombstones and every
  **live** record that references one of them (transactions `accountUuid` / `toAccountUuid` / `categoryUuid`,
  recurring rules, merchant rules, import items, budgets) is changed to the canonical uuid. Changed records are
  stamped (`updatedAt = max(now, old + 1)`, `deviceId` = this device) so they are pushed like any local change.
- Account starting balance: the canonical keeps its own. If no live transaction or recurring rule uses the canonical
  account but another one in the group is used, the canonical takes the starting balance of the most used one (tie:
  smallest uuid). Balances are never summed (the usual cause is the same opening balance typed twice).
- The group is archived only if all members are.
- Budgets that end on the same category and `startPeriod`: keep the one already on the canonical category, else the
  smallest uuid; the others become tombstones. A tombstone sitting on that slot is brought back with the winner's data
  (the unique index on category and period includes tombstones).
- Nothing is hard deleted; a second run changes nothing. A tombstoned duplicate that is brought back by an old live
  reference is merged again on the next run. Debts are not merged.

The phone does this after every pull and pushes the result. The web app does it in memory after every pull and does
not push the result by itself (its edits are pushed as before).

### Default categories

The 16 default categories have fixed uuids `de7a0c47-ca7e-4000-8000-<12 digit number>` (1..12 expenses, 101..104
income, see `DefaultCategoryCatalog`) whatever the language, and are seeded with `updatedAt = 1`, so any edit or
deletion on any device wins over a seed and two installs never create two copies. They are seeded only when the
categories table has no row at all.

## One sync, in this order

1. **List** the folder. No `pik-sync.json`: sync is not set up (or the data was deleted).
2. **Pull.** If `snapshot.bin` changed since this device last read it (compare Drive's modified time and md5), read it,
   apply its records and raise `lastApplied[d]` to `seqs[d]` for every device `d` other than this one. Then, for
   every other device in ascending `seq`, read each `chg_<d>_<seq>.bin` with `seq > lastApplied[d]`, set
   `lastApplied[d] = seq`. If a listed file has vanished, stop with that device (a newer snapshot covers it). Apply
   all collected records (plus the pending ones) in one transaction, then run the duplicate merge (below).
3. **Push.** Take the records this device changed after `lastPushedAt` (`deviceId == own` and `updatedAt >
   lastPushedAt`); on the first sync of a device take every record except those just read unchanged. Write them as
   `chg_<own>_<seq>` with `seq = max(nextSeq, highest own seq on Drive + 1)`, then remember `lastPushedAt` (the
   highest `updatedAt` of the pushed records of this device) and `nextSeq = seq + 1`. Nothing to push: no file.
4. **Compact** (only when no record is pending). If there are more than 50 change files, or the snapshot (or the
   oldest change file when there is none) is older than 7 days: write `snapshot.bin` with every local record and
   `seqs = lastApplied` (including the own highest seq). Then list again and, if `snapshot.bin` is still the one just
   written, delete every change file `chg_d_n` with `n <= seqs[d]` (own and others'). If another device replaced the
   snapshot in the meantime, delete nothing.

Device local state (not synced, not in the app backup): `lastPushedAt`, `nextSeq`, `lastApplied`, the snapshot
version last read, the pending records, and whether the first push happened.

## Wrong passphrase, damaged files

A GCM tag failure on any file means a wrong key or a damaged file; stop and report it, never skip the file. A file whose
`formatVersion` is newer than the reader's must stop the sync with an "update the app" message.

## Known limitations

- Duplicates created before the fixed default uuids existed are merged by name only: a default category seeded in
  Italian on one install and in English on another is not recognised as the same.
- Restoring a backup on a device with sync on deletes rows without tombstones, so records that are on Drive come back
  (transactions are not merged by name). Turn sync off before restoring.
- `updatedAt` comes from each device's clock; a wrong clock wins conflicts it should lose.
- Changing the passphrase is not supported.
