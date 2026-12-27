package com.forgebuild.everbrowse.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.app.NotificationCompat
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.forgebuild.everbrowse.BrowserTab
import com.forgebuild.everbrowse.MainActivity
import com.forgebuild.everbrowse.R
import com.forgebuild.everbrowse.core.SitePerms
import com.forgebuild.everbrowse.core.hostOf
import org.json.JSONObject

fun originOf(url: String): String = Uri.parse(url).let { u ->
    if (u.scheme == null || u.authority == null) "" else "${u.scheme}://${u.authority}"
}

/** What the app adds to every page: element hiding and the Notification API. */
object PageFeatures {
    class Note(val profile: String?, val tabUid: String, val reply: JavaScriptReplyProxy, val pageId: String)

    val notes = HashMap<String, Note>()
    /** Set by the activity: shows the Allow or Block question. */
    var ask: ((origin: String, kind: SitePerms.Kind, answer: (Boolean?) -> Unit) -> Unit)? = null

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

    private const val NOTIFY_SCRIPT = """
        (function () {
          if (!window.__ebNotify || window.__ebNotifyReady) return;
          window.__ebNotifyReady = true;
          var waiting = {}, shown = {}, next = 0, run = Math.random().toString(36).slice(2);
          function state() { try { return EverBrowseSite.state(location.origin); } catch (e) { return 'denied'; } }
          function send(m) { __ebNotify.postMessage(JSON.stringify(m)); }
          function fire(n, type) { var e = new Event(type); if (n['on' + type]) n['on' + type](e); n.dispatchEvent(e); }
          __ebNotify.onmessage = function (e) {
            var m = JSON.parse(e.data);
            if (m.type === 'answer' && waiting[m.id]) { waiting[m.id](m.state); delete waiting[m.id]; }
            if (m.type === 'click' && shown[m.id]) { window.focus(); fire(shown[m.id], 'click'); }
          };
          class Notification extends EventTarget {
            constructor(title, options) {
              super();
              var o = options || {}, self = this, id = run + (++next);
              this.title = String(title); this.body = o.body || ''; this.tag = o.tag || ''; this.data = o.data;
              this.close = function () { send({type: 'close', id: id, tag: self.tag}); };
              if (state() !== 'granted') { setTimeout(function () { fire(self, 'error'); }, 0); return; }
              shown[id] = this;
              send({type: 'show', id: id, title: this.title, body: this.body, tag: this.tag});
              setTimeout(function () { fire(self, 'show'); }, 0);
            }
            static get permission() { return state(); }
            static requestPermission(callback) {
              return new Promise(function (ok) {
                var id = run + (++next);
                waiting[id] = function (s) { if (callback) callback(s); ok(s); };
                send({type: 'request', id: id});
              });
            }
          }
          window.Notification = Notification;
          if (window.ServiceWorkerRegistration) ServiceWorkerRegistration.prototype.showNotification =
            function (t, o) { new Notification(t, o); return Promise.resolve(); };
          if (navigator.permissions) {
            var query = navigator.permissions.query.bind(navigator.permissions);
            navigator.permissions.query = function (d) {
              if (d && d.name === 'notifications') {
                var s = state();
                return Promise.resolve({name: d.name, state: s === 'default' ? 'prompt' : s, onchange: null});
              }
              return query(d);
            };
          }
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
            @JavascriptInterface fun state(origin: String): String {
                if (!SitePerms.secure(origin, debug)) return "denied"
                return when (data.permissions.get(origin, SitePerms.Kind.NOTIFICATIONS)) {
                    true -> "granted"; false -> "denied"; null -> "default"
                }
            }
        }, "EverBrowseSite")
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        WebViewCompat.addDocumentStartJavaScript(web, HIDE_SCRIPT, setOf("*"))
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        WebViewCompat.addWebMessageListener(web, "__ebNotify", setOf("*")) { view, message, sourceOrigin, mainFrame, reply ->
            val origin = sourceOrigin.toString().trimEnd('/')
            val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return@addWebMessageListener
            // Secure pages only; frames only when they belong to the site in the address bar.
            val allowed = SitePerms.secure(origin, debug) && (mainFrame || origin == originOf(view.url.orEmpty()))
            val id = m.optString("id")
            fun answer(state: String) =
                reply.postMessage(JSONObject().put("type", "answer").put("id", id).put("state", state).toString())
            val granted = data.permissions.get(origin, SitePerms.Kind.NOTIFICATIONS)
            val key = origin + " " + m.optString("tag").ifEmpty { id }
            when (m.optString("type")) {
                "request" -> when {
                    !allowed -> answer("denied")
                    granted != null -> answer(if (granted) "granted" else "denied")
                    else -> ask?.invoke(origin, SitePerms.Kind.NOTIFICATIONS) { yes ->
                        // null: the question was closed, so nothing is remembered.
                        if (yes != null) data.permissions.set(origin, SitePerms.Kind.NOTIFICATIONS, yes)
                        answer(when (yes) { true -> "granted"; false -> "denied"; null -> "default" })
                    } ?: answer("default")
                }
                "show" -> if (allowed && granted == true) {
                    notes[key] = Note(tab.profileId, tab.uid, reply, id)
                    show(context, key, origin, m.optString("title"), m.optString("body"))
                }
                "close" -> context.getSystemService(NotificationManager::class.java).cancel(key, 0)
            }
        }
        WebViewCompat.addDocumentStartJavaScript(web, NOTIFY_SCRIPT, setOf("*"))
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
