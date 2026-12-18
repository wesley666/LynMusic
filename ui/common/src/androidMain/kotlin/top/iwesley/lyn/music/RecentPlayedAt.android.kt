package top.iwesley.lyn.music

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

actual fun formatRecentPlayedAt(lastPlayedAt: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(lastPlayedAt))
