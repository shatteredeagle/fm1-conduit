package fm1.conduit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Installs run here, not in a ViewModel scope: leaving the screen must never cancel a write in progress. */
object AppScope { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
