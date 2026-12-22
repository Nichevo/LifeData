package app.lifedata.data

import kotlinx.coroutines.sync.Mutex

/**
 * Held by anything that reads records and then rewrites them: detection, your corrections,
 * imports and place naming. Without it, two running at once can undo each other's work.
 * Not re-entrant: never call one locked function from inside another.
 */
internal val dataLock = Mutex()
