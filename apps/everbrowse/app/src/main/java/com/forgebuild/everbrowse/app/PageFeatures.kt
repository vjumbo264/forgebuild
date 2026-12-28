package com.forgebuild.everbrowse.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.forgebuild.everbrowse.BrowserTab
import com.forgebuild.everbrowse.LiveWebView
import com.forgebuild.everbrowse.MainActivity
import com.forgebuild.everbrowse.R
import com.forgebuild.everbrowse.core.ExternalUrlPolicy
import com.forgebuild.everbrowse.core.SitePerms
import com.forgebuild.everbrowse.core.hostOf
import org.json.JSONObject

fun originOf(url: String): String = Uri.parse(url).let { u ->
    if (u.scheme == null || u.authority == null) "" else "${u.scheme}://${u.authority}"
}

/**
 * What the app adds to every page:
 * - Ad-blocker cosmetic hiding
 * - Origin-gated Notification API (aligned with Android 13+ POST_NOTIFICATIONS, no fake push)
 * - Origin-gated, user-gesture-gated Clipboard read/write
 * - Origin-gated, user-gesture-gated Web Share
 * - Origin-gated Screen Wake Lock
 * - navigator.permissions.query sync for supported permissions
 */
object PageFeatures {
    class Note(val profile: String?, val tabUid: String, val reply: JavaScriptReplyProxy, val pageId: String)

    val notes = HashMap<String, Note>()
    /** Set by the activity: shows the Allow or Block question for a tab's origin. */
    var ask: ((tab: BrowserTab, origin: String, kind: SitePerms.Kind, answer: (Boolean?) -> Unit) -> Unit)? = null
    /** Set by the activity: launches an Android share sheet for Web Share. */
    var share: ((title: String?, text: String?, url: String?) -> Boolean)? = null
    /** Set by the activity: recomputes FLAG_KEEP_SCREEN_ON across tabs. */
    var onWakeLockChanged: (() -> Unit)? = null

    private fun osNotificationsGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun osGranted(context: Context, kind: SitePerms.Kind): Boolean = when (kind) {
        SitePerms.Kind.NOTIFICATIONS -> osNotificationsGranted(context)
        SitePerms.Kind.CAMERA -> ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        SitePerms.Kind.MICROPHONE -> ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        SitePerms.Kind.LOCATION ->
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        else -> true
    }

    private fun effectiveState(context: Context, data: BrowserData, tab: BrowserTab, origin: String, kind: SitePerms.Kind, debug: Boolean): String {
        if (!SitePerms.secure(origin, debug)) return "denied"
        return when (data.permissions.get(origin, kind, guest = tab.profileId == null)) {
            true -> if (osGranted(context, kind)) "granted" else "denied"
            false -> "denied"
            null -> "default"
        }
    }

    fun clearTab(tab: BrowserTab) {
        notes.entries.removeIf { it.value.tabUid == tab.uid }
        if (tab.wakeLockCount > 0) {
            tab.wakeLockCount = 0
            onWakeLockChanged?.invoke()
        }
    }

    private const val HIDE_SCRIPT = """
        (function () {
          try {
            var css = window.EverBrowseAds && EverBrowseAds.css(location.hostname);
            if (!css) return;
            var s = document.createElement('style'); s.textContent = css;
            var host = document.head || document.documentElement;
            if (host) host.appendChild(s);
            else document.addEventListener('DOMContentLoaded', function () {
              (document.head || document.documentElement).appendChild(s);
            }, {once: true});
          } catch (e) {}
        })();"""

    private const val CAPABILITIES_SCRIPT = """
        (function () {
          if (window.__ebCapsReady) return;
          window.__ebCapsReady = true;
          var run = Math.random().toString(36).slice(2), next = 0;

          function permState(kind) {
            try { return EverBrowseSite.stateFor(location.origin, kind); } catch (e) { return 'denied'; }
          }
          function hasGesture() {
            return !!(navigator.userActivation && navigator.userActivation.isActive);
          }

          // ---------------- Notifications (no fake PushManager!) ----------------
          if (window.__ebNotify) {
            var nWait = {}, nShown = {};
            function nSend(m) { __ebNotify.postMessage(JSON.stringify(m)); }
            function fire(n, type) { var e = new Event(type); if (n['on' + type]) n['on' + type](e); n.dispatchEvent(e); }
            __ebNotify.onmessage = function (e) {
              var m = JSON.parse(e.data);
              if (m.type === 'answer' && nWait[m.id]) { nWait[m.id](m.state); delete nWait[m.id]; }
              if (m.type === 'click' && nShown[m.id]) { window.focus(); fire(nShown[m.id], 'click'); }
            };
            class Notification extends EventTarget {
              constructor(title, options) {
                super();
                var o = options || {}, self = this, id = run + (++next);
                this.title = String(title); this.body = o.body || ''; this.tag = o.tag || ''; this.data = o.data;
                this.close = function () { nSend({type: 'close', id: id, tag: self.tag}); };
                if (permState('NOTIFICATIONS') !== 'granted') {
                  setTimeout(function () { fire(self, 'error'); }, 0);
                  return;
                }
                nShown[id] = this;
                nSend({type: 'show', id: id, title: this.title, body: this.body, tag: this.tag});
                setTimeout(function () { fire(self, 'show'); }, 0);
              }
              static get permission() { return permState('NOTIFICATIONS'); }
              static requestPermission(callback) {
                return new Promise(function (ok) {
                  var id = run + (++next);
                  nWait[id] = function (s) { if (callback) callback(s); ok(s); };
                  nSend({type: 'request', id: id});
                });
              }
            }
            window.Notification = Notification;
            if (window.ServiceWorkerRegistration) {
              ServiceWorkerRegistration.prototype.showNotification = function (t, o) {
                if (permState('NOTIFICATIONS') !== 'granted') {
                  return Promise.reject(new TypeError('Notification permission denied'));
                }
                new Notification(t, o);
                return Promise.resolve();
              };
            }
          }

          // ---------------- Clipboard (origin + gesture gated) ----------------
          if (window.__ebClipboard) {
            var cWait = {};
            __ebClipboard.onmessage = function (e) {
              var m = JSON.parse(e.data);
              var cb = cWait[m.id];
              if (!cb) return;
              delete cWait[m.id];
              if (m.ok) cb.ok(m.text);
              else cb.no(new DOMException(m.error || 'Clipboard access denied', m.name || 'NotAllowedError'));
            };
            function clipCall(type, text) {
              return new Promise(function (ok, no) {
                if (type === 'read' && !hasGesture()) {
                  return no(new DOMException('Clipboard read requires a user gesture', 'NotAllowedError'));
                }
                var id = run + (++next);
                cWait[id] = {ok: ok, no: no};
                __ebClipboard.postMessage(JSON.stringify({type: type, id: id, text: text || '', gesture: hasGesture()}));
              });
            }
            var origClip = navigator.clipboard;
            var polyClip = {
              readText: function () { return clipCall('read'); },
              writeText: function (text) {
                if (origClip && origClip.writeText) {
                  return origClip.writeText(String(text)).catch(function () { return clipCall('write', String(text)); });
                }
                return clipCall('write', String(text));
              }
            };
            if (origClip && origClip.read) polyClip.read = origClip.read.bind(origClip);
            if (origClip && origClip.write) polyClip.write = origClip.write.bind(origClip);
            try {
              Object.defineProperty(navigator, 'clipboard', {get: function () { return polyClip; }, configurable: true});
            } catch (e) {}
          }

          // ---------------- Web Share (origin + gesture gated) ----------------
          if (window.__ebShare) {
            var sWait = {};
            __ebShare.onmessage = function (e) {
              var m = JSON.parse(e.data);
              var cb = sWait[m.id];
              if (!cb) return;
              delete sWait[m.id];
              if (m.ok) cb.ok();
              else cb.no(new DOMException(m.error || 'Share cancelled', m.name || 'AbortError'));
            };
            function validShareUrl(u) {
              if (!u) return true;
              try { var p = new URL(u, location.href).protocol; return p === 'https:' || p === 'http:'; } catch (e) { return false; }
            }
            if (!navigator.canShare) {
              navigator.canShare = function (d) {
                if (!d || typeof d !== 'object') return false;
                if (d.url && !validShareUrl(d.url)) return false;
                return !!(d.title || d.text || d.url);
              };
            }
            if (!navigator.share) {
              navigator.share = function (d) {
                return new Promise(function (ok, no) {
                  if (!hasGesture()) return no(new DOMException('Share requires a user gesture', 'NotAllowedError'));
                  if (!d || !navigator.canShare(d)) return no(new TypeError('Nothing valid to share'));
                  var url = d.url ? new URL(d.url, location.href).href : '';
                  var id = run + (++next);
                  sWait[id] = {ok: ok, no: no};
                  __ebShare.postMessage(JSON.stringify({id: id, title: d.title || '', text: d.text || '', url: url, gesture: hasGesture()}));
                });
              };
            }
          }

          // ---------------- Screen Wake Lock (origin gated) ----------------
          if (window.__ebWakeLock) {
            var wlWait = {};
            __ebWakeLock.onmessage = function (e) {
              var m = JSON.parse(e.data);
              var cb = wlWait[m.id];
              if (!cb) return;
              delete wlWait[m.id];
              if (m.ok) cb.ok();
              else cb.no(new DOMException(m.error || 'Wake lock denied', 'NotAllowedError'));
            };
            function makeSentinel(lockId) {
              var released = false;
              var target = new EventTarget();
              target.type = 'screen';
              Object.defineProperty(target, 'released', {get: function () { return released; }});
              target.onrelease = null;
              target.release = function () {
                if (released) return Promise.resolve();
                released = true;
                __ebWakeLock.postMessage(JSON.stringify({type: 'release', id: lockId}));
                var ev = new Event('release');
                if (target.onrelease) target.onrelease(ev);
                target.dispatchEvent(ev);
                return Promise.resolve();
              };
              window.addEventListener('pagehide', function () { target.release(); }, {once: true});
              return target;
            }
            var wakeLockApi = {
              request: function (type) {
                if (type && type !== 'screen') return Promise.reject(new TypeError('Unsupported wake lock type'));
                return new Promise(function (ok, no) {
                  var id = run + (++next);
                  wlWait[id] = {ok: function () { ok(makeSentinel(id)); }, no: no};
                  __ebWakeLock.postMessage(JSON.stringify({type: 'request', id: id}));
                });
              }
            };
            try {
              Object.defineProperty(navigator, 'wakeLock', {get: function () { return wakeLockApi; }, configurable: true});
            } catch (e) {}
          }

          // ---------------- navigator.permissions.query sync ----------------
          (function () {
            var perms = navigator.permissions;
            var origQuery = perms && perms.query ? perms.query.bind(perms) : null;
            var map = {
              'notifications': 'NOTIFICATIONS',
              'clipboard-read': 'CLIPBOARD_READ',
              'camera': 'CAMERA',
              'microphone': 'MICROPHONE',
              'geolocation': 'LOCATION',
              'midi': 'MIDI'
            };
            function status(name, state) {
              return {name: name, state: state, onchange: null, addEventListener: function(){}, removeEventListener: function(){}, dispatchEvent: function(){ return true; }};
            }
            function wrappedQuery(d) {
              if (d && map[d.name]) {
                var s = permState(map[d.name]);
                return Promise.resolve(status(d.name, s === 'default' ? 'prompt' : s));
              }
              if (d && d.name === 'clipboard-write') {
                return Promise.resolve(status(d.name, window.isSecureContext ? 'granted' : 'denied'));
              }
              return origQuery ? origQuery(d) : Promise.reject(new TypeError('Permission not supported'));
            }
            try {
              if (window.Permissions && Permissions.prototype) {
                Object.defineProperty(Permissions.prototype, 'query', {value: wrappedQuery, configurable: true, writable: true});
              }
            } catch (e) {}
            try {
              if (perms) {
                Object.defineProperty(perms, 'query', {value: wrappedQuery, configurable: true, writable: true});
              }
            } catch (e) {}
            try {
              if (!perms) {
                Object.defineProperty(navigator, 'permissions', {value: {query: wrappedQuery}, configurable: true});
              }
            } catch (e) {}
          })();
        })();"""

    /** Call once, before the WebView loads anything. */
    fun attach(tab: BrowserTab, web: WebView, data: BrowserData) {
        val context = web.context.applicationContext
        val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

        web.addJavascriptInterface(object {
            @JavascriptInterface fun css(host: String): String =
                if (data.settings.adblockOn(hostOf(tab.pageUrl))) Ads.engine.css(host.lowercase()) else ""
        }, "EverBrowseAds")

        web.addJavascriptInterface(object {
            @JavascriptInterface fun state(origin: String): String =
                effectiveState(context, data, tab, origin, SitePerms.Kind.NOTIFICATIONS, debug)

            @JavascriptInterface fun stateFor(origin: String, kindName: String): String {
                val kind = SitePerms.Kind.entries.firstOrNull { it.name == kindName } ?: return "denied"
                return effectiveState(context, data, tab, origin, kind, debug)
            }
        }, "EverBrowseSite")

        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        WebViewCompat.addDocumentStartJavaScript(web, HIDE_SCRIPT, setOf("*"))
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return

        fun allowedOrigin(view: WebView, sourceOrigin: Uri, mainFrame: Boolean): String? {
            val origin = sourceOrigin.toString().trimEnd('/')
            val ok = SitePerms.secure(origin, debug) && (mainFrame || origin == originOf(view.url.orEmpty()))
            return if (ok) origin else null
        }

        fun hasRealGesture(view: WebView, m: JSONObject): Boolean =
            m.optBoolean("gesture", false) && ((view as? LiveWebView)?.hasRecentGesture() != false)

        // 1. Notifications
        WebViewCompat.addWebMessageListener(web, "__ebNotify", setOf("*")) { view, message, sourceOrigin, mainFrame, reply ->
            if (tab.isDestroyed) return@addWebMessageListener
            val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return@addWebMessageListener
            val origin = sourceOrigin.toString().trimEnd('/')
            val allowed = allowedOrigin(view, sourceOrigin, mainFrame) != null
            val id = m.optString("id")
            val isGuest = tab.profileId == null
            fun answer(state: String) {
                runCatching { reply.postMessage(JSONObject().put("type", "answer").put("id", id).put("state", state).toString()) }
            }
            val key = origin + " " + m.optString("tag").ifEmpty { id }
            when (m.optString("type")) {
                "request" -> when {
                    !allowed -> answer("denied")
                    else -> {
                        val stored = data.permissions.get(origin, SitePerms.Kind.NOTIFICATIONS, guest = isGuest)
                        if (stored != null) {
                            val st = if (stored && osNotificationsGranted(context)) "granted" else "denied"
                            answer(st)
                        } else {
                            ask?.invoke(tab, origin, SitePerms.Kind.NOTIFICATIONS) { yes ->
                                // null: dialog dismissed, nothing remembered.
                                if (yes != null) data.permissions.set(origin, SitePerms.Kind.NOTIFICATIONS, yes, guest = isGuest)
                                val st = when (yes) {
                                    true -> if (osNotificationsGranted(context)) "granted" else "denied"
                                    false -> "denied"
                                    null -> "default"
                                }
                                answer(st)
                            } ?: answer("default")
                        }
                    }
                }
                "show" -> if (allowed &&
                    data.permissions.get(origin, SitePerms.Kind.NOTIFICATIONS, guest = isGuest) == true &&
                    osNotificationsGranted(context)
                ) {
                    notes[key] = Note(tab.profileId, tab.uid, reply, id)
                    show(context, key, origin, m.optString("title"), m.optString("body"))
                }
                "close" -> context.getSystemService(NotificationManager::class.java).cancel(key, 0)
            }
        }

        // 2. Clipboard read/write
        WebViewCompat.addWebMessageListener(web, "__ebClipboard", setOf("*")) { view, message, sourceOrigin, mainFrame, reply ->
            if (tab.isDestroyed) return@addWebMessageListener
            val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return@addWebMessageListener
            val id = m.optString("id")
            fun send(ok: Boolean, text: String = "", error: String = "", name: String = "NotAllowedError") {
                runCatching { reply.postMessage(JSONObject().put("id", id).put("ok", ok).put("text", text).put("error", error).put("name", name).toString()) }
            }
            val origin = allowedOrigin(view, sourceOrigin, mainFrame)
                ?: return@addWebMessageListener send(false, error = "Clipboard requires a secure origin and matching frame")
            val isGuest = tab.profileId == null
            when (m.optString("type")) {
                "write" -> {
                    if (!hasRealGesture(view, m)) return@addWebMessageListener send(false, error = "Clipboard write requires a user gesture")
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm.setPrimaryClip(ClipData.newPlainText("web", m.optString("text")))
                    send(true)
                }
                "read" -> {
                    if (!hasRealGesture(view, m)) return@addWebMessageListener send(false, error = "Clipboard read requires a user gesture")
                    fun doRead() {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        send(true, text = text)
                    }
                    when (data.permissions.get(origin, SitePerms.Kind.CLIPBOARD_READ, guest = isGuest)) {
                        true -> doRead()
                        false -> send(false, error = "Clipboard access blocked for this site")
                        null -> ask?.invoke(tab, origin, SitePerms.Kind.CLIPBOARD_READ) { yes ->
                            if (yes != null) data.permissions.set(origin, SitePerms.Kind.CLIPBOARD_READ, yes, guest = isGuest)
                            if (yes == true) doRead() else send(false, error = "Clipboard access denied")
                        } ?: send(false, error = "Clipboard access denied")
                    }
                }
            }
        }

        // 3. Web Share
        WebViewCompat.addWebMessageListener(web, "__ebShare", setOf("*")) { view, message, sourceOrigin, mainFrame, reply ->
            if (tab.isDestroyed) return@addWebMessageListener
            val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return@addWebMessageListener
            val id = m.optString("id")
            fun send(ok: Boolean, error: String = "", name: String = "AbortError") {
                runCatching { reply.postMessage(JSONObject().put("id", id).put("ok", ok).put("error", error).put("name", name).toString()) }
            }
            if (allowedOrigin(view, sourceOrigin, mainFrame) == null) {
                return@addWebMessageListener send(false, "Share requires a secure origin", "NotAllowedError")
            }
            if (!hasRealGesture(view, m)) {
                return@addWebMessageListener send(false, "Share requires a user gesture", "NotAllowedError")
            }
            val safeUrl = ExternalUrlPolicy.safeShareUrl(m.optString("url").takeIf { it.isNotBlank() })
            val title = m.optString("title").takeIf { it.isNotBlank() }
            val text = m.optString("text").takeIf { it.isNotBlank() }
            if (title == null && text == null && safeUrl == null) {
                return@addWebMessageListener send(false, "Nothing valid to share", "TypeError")
            }
            val ok = share?.invoke(title, text, safeUrl) == true
            send(ok, if (ok) "" else "Could not open share sheet")
        }

        // 4. Screen Wake Lock
        WebViewCompat.addWebMessageListener(web, "__ebWakeLock", setOf("*")) { view, message, sourceOrigin, mainFrame, reply ->
            if (tab.isDestroyed) return@addWebMessageListener
            val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return@addWebMessageListener
            val id = m.optString("id")
            fun send(ok: Boolean, error: String = "") {
                runCatching { reply.postMessage(JSONObject().put("id", id).put("ok", ok).put("error", error).toString()) }
            }
            if (allowedOrigin(view, sourceOrigin, mainFrame) == null) {
                return@addWebMessageListener send(false, "Wake Lock requires a secure origin")
            }
            when (m.optString("type")) {
                "request" -> {
                    tab.wakeLockCount++
                    onWakeLockChanged?.invoke()
                    send(true)
                }
                "release" -> {
                    tab.wakeLockCount = (tab.wakeLockCount - 1).coerceAtLeast(0)
                    onWakeLockChanged?.invoke()
                    send(true)
                }
            }
        }

        WebViewCompat.addDocumentStartJavaScript(web, CAPABILITIES_SCRIPT, setOf("*"))
    }

    private fun show(context: Context, key: String, origin: String, title: String, body: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("web", "Website notifications", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(context, MainActivity::class.java).setData(Uri.parse("ebnote:" + Uri.encode(key)))
            .putExtra("eb_note", key).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val builder = NotificationCompat.Builder(context, "web")
            .setSmallIcon(R.drawable.ic_stat_everbrowse)
            .setContentTitle(title.take(120)).setContentText(body.take(400))
            .setSubText(hostOf(origin))
            .setLargeIcon(Favicons.load(context, hostOf(origin)))
            .setAutoCancel(true)
            .setGroup("web:$key") // own group, so a tap is never swallowed by the auto-grouped downloads
            .setContentIntent(PendingIntent.getActivity(context, key.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        runCatching { manager.notify(key, 0, builder.build()) }
    }
}
