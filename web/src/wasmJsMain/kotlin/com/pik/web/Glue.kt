package com.pik.web

import kotlin.js.JsString
import kotlin.js.Promise

// The little JavaScript this app needs: Google Identity Services (sign in), the Drive REST calls (fetch) and
// localStorage for non-secret settings. Every asynchronous call resolves to "OK:<payload>" or "ERR:<reason>" and
// never rejects, so Kotlin handles one kind of answer. The access token is only ever held in memory.

/** Opens Google's consent popup. Must be called straight from a click handler (popup blockers). */
@JsFun(
    """(clientId, scope, prompt) => new Promise((resolve) => {
  try {
    if (!(globalThis.google && google.accounts && google.accounts.oauth2)) { resolve('ERR:gsi_not_loaded'); return; }
    const client = google.accounts.oauth2.initTokenClient({
      client_id: clientId,
      scope: scope,
      callback: (r) => {
        if (r && r.access_token) resolve('OK:' + r.access_token);
        else resolve('ERR:' + ((r && (r.error_description || r.error)) || 'unknown'));
      },
      error_callback: (e) => resolve('ERR:' + ((e && e.type) || 'popup')),
    });
    client.requestAccessToken({ prompt: prompt });
  } catch (e) { resolve('ERR:' + e); }
})""",
)
internal external fun jsRequestGoogleToken(clientId: String, scope: String, prompt: String): Promise<JsString>

@JsFun("""(token) => { try { google.accounts.oauth2.revoke(token, () => {}); } catch (e) {} }""")
internal external fun jsRevokeGoogleToken(token: String)

/** All files of the appDataFolder, newest first, as the JSON array of Drive's file resources. */
@JsFun(
    """(token) => (async () => {
  try {
    const out = [];
    let page = '';
    do {
      const url = 'https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&pageSize=1000'
        + '&orderBy=modifiedTime%20desc&fields=nextPageToken,files(id,name,modifiedTime,md5Checksum,size)'
        + (page ? '&pageToken=' + encodeURIComponent(page) : '');
      const r = await fetch(url, { headers: { Authorization: 'Bearer ' + token }, cache: 'no-store' });
      if (!r.ok) return 'ERR:' + r.status;
      const j = await r.json();
      for (const f of (j.files || [])) out.push(f);
      page = j.nextPageToken || '';
    } while (page);
    return 'OK:' + JSON.stringify(out);
  } catch (e) { return 'ERR:net'; }
})()""",
)
internal external fun jsDriveList(token: String): Promise<JsString>

/** The content of one file as standard base64 (alt=media). */
@JsFun(
    """(token, id) => (async () => {
  try {
    const r = await fetch('https://www.googleapis.com/drive/v3/files/' + encodeURIComponent(id) + '?alt=media',
      { headers: { Authorization: 'Bearer ' + token }, cache: 'no-store' });
    if (!r.ok) return 'ERR:' + r.status;
    const blob = await r.blob();
    return await new Promise((resolve) => {
      const reader = new FileReader();
      reader.onload = () => { const s = String(reader.result); resolve('OK:' + s.substring(s.indexOf(',') + 1)); };
      reader.onerror = () => resolve('ERR:read');
      reader.readAsDataURL(blob);
    });
  } catch (e) { return 'ERR:net'; }
})()""",
)
internal external fun jsDriveGet(token: String, id: String): Promise<JsString>

@JsFun("""(key) => { try { return globalThis.localStorage.getItem(key) || ''; } catch (e) { return ''; } }""")
internal external fun jsStorageGet(key: String): String

@JsFun("""(key, value) => { try { globalThis.localStorage.setItem(key, value); } catch (e) {} }""")
internal external fun jsStorageSet(key: String, value: String)

@JsFun("""() => Date.now()""")
internal external fun jsNow(): Double

/**
 * Creates one file in the appDataFolder (multipart upload; the content comes as standard base64). Only creates: the
 * answer is the new file's JSON resource. Never rejects.
 */
@JsFun(
    """(token, name, b64) => (async () => {
  try {
    const bin = atob(b64);
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    const boundary = 'pik' + Math.random().toString(36).slice(2) + Date.now().toString(36);
    const meta = JSON.stringify({ name: name, parents: ['appDataFolder'] });
    const body = new Blob([
      '--' + boundary + '\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n' + meta + '\r\n',
      '--' + boundary + '\r\nContent-Type: application/octet-stream\r\n\r\n',
      bytes,
      '\r\n--' + boundary + '--',
    ]);
    const r = await fetch('https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,modifiedTime,md5Checksum,size', {
      method: 'POST',
      headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'multipart/related; boundary=' + boundary },
      body: body,
    });
    if (!r.ok) return 'ERR:' + r.status;
    return 'OK:' + JSON.stringify(await r.json());
  } catch (e) { return 'ERR:net'; }
})()""",
)
internal external fun jsDriveCreate(token: String, name: String, base64: String): Promise<JsString>

/** While [on] the browser asks before the tab is closed or reloaded (edits that are not on Drive yet). */
@JsFun(
    """(on) => {
  globalThis.__pikUnsaved = on;
  if (!globalThis.__pikUnloadHook) {
    globalThis.__pikUnloadHook = true;
    globalThis.addEventListener('beforeunload', (e) => {
      if (globalThis.__pikUnsaved) { e.preventDefault(); e.returnValue = ''; return ''; }
    });
  }
}""",
)
internal external fun jsSetUnsavedWarning(on: Boolean)

@JsFun("""(message) => { try { return globalThis.confirm(message); } catch (e) { return true; } }""")
internal external fun jsConfirm(message: String): Boolean

/**
 * Keyboard shortcuts for the whole page: "n" (new transaction) while no text field has the focus. The page records
 * it and Kotlin takes it with [jsTakeShortcut] (a short poll; no callbacks cross the boundary).
 */
@JsFun(
    """() => {
  if (globalThis.__pikShortcutHook) return;
  globalThis.__pikShortcutHook = true;
  globalThis.__pikShortcut = '';
  globalThis.addEventListener('keydown', (e) => {
    if (e.ctrlKey || e.metaKey || e.altKey || e.isComposing) return;
    const t = e.target;
    const tag = t && t.tagName ? t.tagName.toLowerCase() : '';
    if (tag === 'input' || tag === 'textarea' || tag === 'select' || (t && t.isContentEditable)) return;
    if (e.key === 'n' || e.key === 'N') { globalThis.__pikShortcut = 'new'; e.preventDefault(); }
  });
}""",
)
internal external fun jsInstallShortcuts()

@JsFun("""() => { const s = globalThis.__pikShortcut || ''; globalThis.__pikShortcut = ''; return s; }""")
internal external fun jsTakeShortcut(): String
