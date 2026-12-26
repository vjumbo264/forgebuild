package com.forgebuild.everbrowse.core

/**
 * A compact reader for Adblock Plus filter lists (EasyList syntax): blocking rules, @@ exceptions,
 * the common options and element hiding. Rules using options it does not understand are skipped,
 * so an unsupported rule can never block more than its author meant.
 */
class Adblock private constructor() {
    enum class Type { SCRIPT, IMAGE, STYLESHEET, XHR, SUBDOCUMENT, DOCUMENT, FONT, MEDIA, POPUP, OTHER }

    private class Rule(
        val pattern: String,
        val regex: Boolean,
        val types: Set<Type>?,
        val notTypes: Set<Type>,
        val thirdParty: Boolean?,
        val domains: List<String>,
        val notDomains: List<String>,
        val matchCase: Boolean,
    ) {
        @Volatile private var compiled: Regex? = null
        fun regex(): Regex = compiled ?: build().also { compiled = it }

        private fun build(): Regex {
            val options = if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
            var p = pattern
            val out = StringBuilder()
            if (p.startsWith("||")) { out.append("^[a-z][a-z0-9+.-]*://(?:[^/?#]*\\.)?"); p = p.substring(2) }
            else if (p.startsWith("|")) { out.append('^'); p = p.substring(1) }
            val end = p.endsWith("|")
            if (end) p = p.dropLast(1)
            for (c in p) when (c) {
                '*' -> out.append(".*")
                '^' -> out.append("(?:[^a-zA-Z0-9_.%-]|$)")
                else -> { if (c in "\\.[]{}()+?|$^") out.append('\\'); out.append(c) }
            }
            if (end) out.append('$')
            return Regex(out.toString(), options)
        }
    }

    private class Index {
        private val byToken = HashMap<String, ArrayList<Rule>>()
        private val rest = ArrayList<Rule>()

        fun add(rule: Rule) {
            val token = if (rule.regex) null else bestToken(rule.pattern)
            if (token == null) rest.add(rule) else byToken.getOrPut(token) { ArrayList(1) }.add(rule)
        }

        fun find(url: String, tokens: List<String>, ok: (Rule) -> Boolean): Boolean {
            for (t in tokens) byToken[t]?.let { list -> for (r in list) if (ok(r) && r.regex().containsMatchIn(url)) return true }
            for (r in rest) if (ok(r) && r.regex().containsMatchIn(url)) return true
            return false
        }

        /** A run of letters and digits that must appear whole in any matching URL. */
        private fun bestToken(pattern: String): String? {
            var best: String? = null
            var i = 0
            while (i < pattern.length) {
                if (!pattern[i].isLetterOrDigit() && pattern[i] != '%') { i++; continue }
                var j = i
                while (j < pattern.length && (pattern[j].isLetterOrDigit() || pattern[j] == '%')) j++
                val bounded = i > 0 && pattern[i - 1] != '*' && j < pattern.length && pattern[j] != '*'
                val word = pattern.substring(i, j).lowercase()
                if (bounded && word.length >= 3 && word !in COMMON && word.length > (best?.length ?: 0)) best = word
                i = j
            }
            return best
        }
    }

    private val block = Index()
    private val allow = Index()
    private val documentAllow = ArrayList<Rule>()
    private val generic = LinkedHashSet<String>()
    private val scoped = HashMap<String, MutableList<String>>()
    private val unhidden = HashMap<String, MutableSet<String>>()
    var ruleCount = 0
        private set

    /** True when this request should be answered with nothing. [page] is the address of the page asking. */
    fun blocks(url: String, page: String, type: Type): Boolean {
        if (!url.startsWith("http") && !url.startsWith("ws")) return false
        val host = hostOf(url)
        val pageHost = hostOf(page)
        if (signIn(host) || signIn(pageHost)) return false
        if (documentAllow.any { it.regex().containsMatchIn(page) && domainsOk(it, pageHost) }) return false
        val third = pageHost.isNotEmpty() && registrable(host) != registrable(pageHost)
        val tokens = tokenize(url)
        val ok = { r: Rule ->
            (r.thirdParty == null || r.thirdParty == third) && type !in r.notTypes &&
                (if (r.types == null) type != Type.DOCUMENT && type != Type.POPUP else type in r.types) &&
                domainsOk(r, pageHost)
        }
        return block.find(url, tokens, ok) && !allow.find(url, tokens, ok)
    }

    /** CSS that hides ad elements on [host]. One rule per selector, so a bad one breaks only itself. */
    fun css(host: String): String {
        if (signIn(host)) return ""
        val suffixes = suffixes(host)
        val off = suffixes.flatMap { unhidden[it].orEmpty() }.toSet() + unhidden[""].orEmpty()
        val out = StringBuilder()
        (generic.asSequence() + suffixes.asSequence().flatMap { scoped[it].orEmpty().asSequence() })
            .filter { it !in off }
            .forEach { out.append(it).append("{display:none!important}\n") }
        return out.toString()
    }

    private fun domainsOk(r: Rule, host: String): Boolean {
        if (r.notDomains.any { host == it || host.endsWith(".$it") }) return false
        return r.domains.isEmpty() || r.domains.any { host == it || host.endsWith(".$it") }
    }

    private fun addLine(raw: String) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return
        val hide = HIDE.find(line)
        if (hide != null) { addHiding(hide); return }
        if ("#?#" in line || "#$#" in line || "##+js" in line || "#@?#" in line) return
        val exception = line.startsWith("@@")
        var body = if (exception) line.substring(2) else line
        var types: MutableSet<Type>? = null
        val notTypes = HashSet<Type>()
        var third: Boolean? = null
        val domains = ArrayList<String>()
        val notDomains = ArrayList<String>()
        var matchCase = false
        var document = false
        val regexRule = body.length > 2 && body.startsWith("/") && body.endsWith("/")
        val dollar = if (regexRule) -1 else body.lastIndexOf('$')
        if (dollar >= 0) {
            for (option in body.substring(dollar + 1).split(',')) {
                val negated = option.startsWith("~")
                val name = option.removePrefix("~")
                val type = OPTION_TYPES[name]
                when {
                    type != null -> if (negated) notTypes.add(type) else (types ?: HashSet<Type>().also { types = it }).add(type)
                    name == "third-party" || name == "3p" -> third = !negated
                    name == "first-party" || name == "1p" -> third = negated
                    name == "match-case" -> matchCase = true
                    name == "important" -> {}
                    name == "document" && exception -> document = true
                    name.startsWith("domain=") -> name.substring(7).split('|').forEach {
                        if (it.startsWith("~")) notDomains.add(it.substring(1)) else domains.add(it)
                    }
                    else -> return
                }
            }
            body = body.substring(0, dollar)
        }
        if (regexRule) return
        if (body.isEmpty() || body == "*") { if (domains.isEmpty()) return }
        val rule = Rule(body, false, types, notTypes, third, domains, notDomains, matchCase)
        if (document) documentAllow.add(rule) else (if (exception) allow else block).add(rule)
        ruleCount++
    }

    private fun addHiding(m: MatchResult) {
        val (where, marker, selector) = m.destructured
        if (selector.startsWith("+js") || ":-abp-" in selector || ":has-text(" in selector || "{" in selector) return
        val hosts = where.split(',').filter { it.isNotEmpty() }
        ruleCount++
        if (marker == "#@#") {
            if (hosts.isEmpty()) unhidden.getOrPut("") { HashSet() }.add(selector)
            else hosts.forEach { unhidden.getOrPut(it) { HashSet() }.add(selector) }
            return
        }
        val include = hosts.filter { !it.startsWith("~") }
        hosts.filter { it.startsWith("~") }.forEach { unhidden.getOrPut(it.substring(1)) { HashSet() }.add(selector) }
        if (include.isEmpty()) generic.add(selector) else include.forEach { scoped.getOrPut(it) { ArrayList() }.add(selector) }
    }

    companion object {
        private val HIDE = Regex("^([^/*|@\"!]*?)(#@?#)(.+)$")
        private val COMMON = setOf("http", "https", "www", "com")
        private val OPTION_TYPES = mapOf(
            "script" to Type.SCRIPT, "image" to Type.IMAGE, "stylesheet" to Type.STYLESHEET, "css" to Type.STYLESHEET,
            "xmlhttprequest" to Type.XHR, "xhr" to Type.XHR, "subdocument" to Type.SUBDOCUMENT, "frame" to Type.SUBDOCUMENT,
            "font" to Type.FONT, "media" to Type.MEDIA, "popup" to Type.POPUP, "other" to Type.OTHER, "ping" to Type.OTHER,
            "websocket" to Type.OTHER)
        private val SIGN_IN = listOf(
            "accounts.google.com", "accounts.youtube.com", "myaccount.google.com", "ssl.gstatic.com", "www.gstatic.com",
            "apis.google.com", "login.microsoftonline.com", "login.live.com", "appleid.apple.com")

        /** Best guess at what a WebView request is for; scripts are the usual unknown. */
        fun classify(url: String, accept: String, mainFrame: Boolean): Type {
            if (mainFrame) return Type.DOCUMENT
            val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()
            return when {
                ext in setOf("js", "mjs") -> Type.SCRIPT
                ext == "css" || accept.startsWith("text/css") -> Type.STYLESHEET
                ext in setOf("png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico") || accept.startsWith("image/") -> Type.IMAGE
                ext in setOf("woff", "woff2", "ttf", "otf") -> Type.FONT
                ext in setOf("mp4", "webm", "m3u8", "mp3", "ts", "m4s") -> Type.MEDIA
                accept.startsWith("text/html") -> Type.SUBDOCUMENT
                ext == "json" || accept.startsWith("application/json") -> Type.XHR
                else -> Type.SCRIPT
            }
        }

        fun signIn(host: String) = SIGN_IN.any { host == it }

        fun of(lists: Sequence<String>): Adblock = Adblock().also { a -> lists.forEach(a::addLine) }

        private fun tokenize(url: String): List<String> =
            url.lowercase().split(Regex("[^a-z0-9%]+")).filter { it.length >= 3 }.distinct()

        private fun suffixes(host: String): List<String> {
            val parts = host.split('.')
            return parts.indices.map { parts.drop(it).joinToString(".") }
        }

        /** Good enough for first/third party without shipping the public suffix list. */
        fun registrable(host: String): String {
            val p = host.split('.')
            if (p.size <= 2 || p.last().all { it.isDigit() }) return host
            val two = p[p.size - 2].length <= 3 && p.last().length == 2
            return p.takeLast(if (two) 3 else 2).joinToString(".")
        }
    }
}
