package rocks.gorjan.gokixp.wp81

import android.graphics.Bitmap

/**
 * What each recent app last looked like, for the cards in the task switcher.
 *
 * Taken by the accessibility service while the app is on screen - Android gives a launcher no
 * way to see another app's windows, and the service is the one thing that may. Kept in memory
 * and nowhere else: a picture of somebody's banking app or messages has no business on disk,
 * and losing them when the process goes costs nothing worse than a card that shows the app's
 * icon until it is next opened. An app that forbids screenshots comes out black, which is the
 * platform keeping its promise to that app.
 */
object AppSnapshots {

    /** Least recently taken first, so the oldest is the one dropped. */
    private val shots = LinkedHashMap<String, Bitmap>(16, 0.75f, true)

    /** Enough for the switcher's twelve, and a little over. */
    private const val MAX = 14

    @Synchronized
    fun put(pkg: String, shot: Bitmap) {
        shots.put(pkg, shot)
        while (shots.size > MAX) {
            val oldest = shots.keys.first()
            shots.remove(oldest)
        }
    }

    @Synchronized
    fun get(pkg: String): Bitmap? = shots[pkg]

    @Synchronized
    fun remove(pkg: String) {
        shots.remove(pkg)
    }
}
