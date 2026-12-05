package fm1.conduit

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Which lessons the learner has finished. One boolean per lesson id in SharedPreferences "learn". */
class LearnProgress(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("learn", Context.MODE_PRIVATE)
    private var done by mutableStateOf(prefs.all.filterValues { it == true }.keys.map { it.removePrefix("done_") }.toSet())

    fun isDone(id: String): Boolean = id in done
    fun markDone(id: String) { if (id in done) return; prefs.edit().putBoolean("done_$id", true).apply(); done = done + id }
    fun clear(id: String) { prefs.edit().remove("done_$id").apply(); done = done - id }
}
