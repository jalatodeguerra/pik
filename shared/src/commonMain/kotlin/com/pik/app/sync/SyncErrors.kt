package com.pik.app.sync

/** Base class of everything that can go wrong while syncing. */
open class SyncException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Google says the app is not (or no longer) allowed to use Drive: the user has to sign in again. */
class SyncAuthException(message: String = "Sign-in needed") : SyncException(message)

/** The network or the server failed; trying again later may work. */
class SyncNetworkException(message: String, cause: Throwable? = null) : SyncException(message, cause)

/** A file could not be decrypted: the key is wrong or the file is damaged. */
class SyncCryptoException(message: String, cause: Throwable? = null) : SyncException(message, cause)

/** A file is not valid sync data, or comes from a newer version of the format. */
class SyncFormatException(message: String, val unsupported: Boolean = false) : SyncException(message)

/** Sync is turned on but pik-sync.json is gone from Drive (the synced data was deleted). */
class SyncNotConfiguredException : SyncException("No sync data on Drive")
