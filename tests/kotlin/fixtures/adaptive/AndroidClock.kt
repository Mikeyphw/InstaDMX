package android.os
object Build {
    object VERSION { var SDK_INT = 33 }
    object VERSION_CODES { const val S = 31 }
}
object SystemClock { fun elapsedRealtime() = 0L }
