package com.metrostart.launcher

/** Timing is driven by the home screen's existing one-second pulse. */
internal class PreviewCycle {
    var showing = false
        private set
    private var next = 0L
    fun reset() {
        showing = false
        next = 0L
    }
    fun advance(now: Long, stagger: Int): Boolean {
        if (next == 0L) next = now + stagger
        if (now < next) return false
        showing = !showing
        next = now + if (showing) 5_000 else 4_000
        return true
    }
}

/** Plain text only. No notification object, rich spans, PendingIntent or message history. */
internal data class NoticePreview(val title: String, val body: String) {
    override fun toString() = "NoticePreview(redacted)"

    companion object {
        private val separators = Regex("[\\s\\p{Z}\\p{Cc}\\u202a-\\u202e\\u2066-\\u2069]+")
        private fun clean(value: CharSequence?, limit: Int): String {
            if (value == null) return ""
            val text = value.take(limit + 1).toString().replace(separators, " ").trim()
            if (text.length <= limit) return text
            return text.take(limit - 1).dropLastWhile { it.isHighSurrogate() } + "…"
        }

        fun from(title: CharSequence?, text: CharSequence?, big: CharSequence? = null,
                 line: CharSequence? = null, message: CharSequence? = null,
                 sender: CharSequence? = null, conversation: CharSequence? = null): NoticePreview? {
            val chat = clean(message, 360)
            val heading = clean(title, 80)
            val who = if (chat.isEmpty()) "" else clean(sender, 60)
            val group = if (chat.isEmpty()) "" else clean(conversation, 80)
            val name = group.ifEmpty { who.ifEmpty { heading } }
            val content = chat.ifEmpty {
                clean(big, 360).ifEmpty { clean(line, 360).ifEmpty { clean(text, 360) } }
            }
            if (content.isEmpty()) return name.takeIf { it.isNotEmpty() }?.let { NoticePreview("", it) }
            val body = if (group.isNotEmpty() && who.isNotEmpty() && who != group)
                "$who：$content" else content
            return NoticePreview(name.takeUnless { it == body }.orEmpty(), body)
        }
    }
}

internal data class NoticeStat(val group:String, val category:String?, val number:Int,
                               val summary:Boolean=false,val progress:Int?=null,val countable:Boolean=true,
                               val preview:NoticePreview?=null) {
    companion object {
        // A non-dismissible message still has a count. Persistent service
        // notifications may supply task progress, but never an unread badge.
        fun countable(category: String?, clearable: Boolean, ongoing: Boolean, service: Boolean) =
            !ongoing && !service && (clearable || category == "msg" || category == "email" || category == "missed_call")
    }
}
internal data class Badge(val count:Int=0,val label:String="",val progress:Int?=null,val missed:Int=0,
                          val preview:NoticePreview?=null) {
    companion object {
        val empty=Badge()

        // Android can publish both a group summary and its children. Count once per group.
        fun from(stats:List<NoticeStat>):Badge {
            val progress=stats.firstNotNullOfOrNull{it.progress}
            var missed=0
            var total=0
            var notificationCount=0
            var allMessages=true
            var provided=true
            val countable=stats.filter{it.countable&&it.progress==null}
            val groups = countable.groupBy { it.group }
            // The listener supplies newest first. A summary cannot displace its own children.
            val preview = countable.firstNotNullOfOrNull { row ->
                if (row.summary && groups.getValue(row.group).any { !it.summary }) null else row.preview
            }
            for(group in groups.values){
                val rows=group.filterNot{it.summary}
                val summary=group.filter{it.summary}
                notificationCount+=rows.size.coerceAtLeast(1)
                val n=maxOf(rows.sumOf{it.number.coerceIn(1,9999)},summary.maxOfOrNull{it.number.coerceIn(1,9999)}?:0)
                total+=n
                val calls=rows.filter{it.category=="missed_call"}.sumOf{it.number.coerceIn(1,9999)}
                missed+=maxOf(calls,summary.filter{it.category=="missed_call"}.maxOfOrNull{it.number.coerceIn(1,9999)}?:0)
                val effective=rows.ifEmpty{summary}
                if(!effective.all{it.category=="msg"||it.category=="email"})allMessages=false
                if(summary.none{it.number>=n} && effective.any{it.number<=0})provided=false
            }
            if(missed>0)return Badge(missed,"未接来电",progress,missed,preview)
            val label=when{
                total==0 -> ""
                !provided -> "通知"
                allMessages -> "消息"
                else -> "提醒"
            }
            return Badge(if(provided)total else notificationCount,label,progress,preview=preview)
        }
    }
}
