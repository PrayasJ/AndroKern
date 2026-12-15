package dev.androkern.app.desktop

/** One touch operation for the compositor: [action] 0 down, 1 up, 2 move, 3 cancel (see [CompositorHost.nativeTouch]). */
data class TouchOp(val action: Int, val pointerId: Int, val x: Float, val y: Float)

/** MotionEvent actions (android.view.MotionEvent), repeated so this stays plain Kotlin. */
object TouchMap {
    private const val DOWN = 0; private const val UP = 1; private const val MOVE = 2; private const val CANCEL = 3
    private const val POINTER_DOWN = 5; private const val POINTER_UP = 6
    private const val MASK = 0xff

    /**
     * Turns one MotionEvent into compositor operations. Down/up apply to the one pointer that changed; move and cancel
     * apply to every pointer. Pointer ids are Android's, so a finger keeps its id for its whole gesture.
     */
    fun ops(action: Int, actionIndex: Int, ids: IntArray, xs: FloatArray, ys: FloatArray): List<TouchOp> {
        val n = ids.size
        return when (action and MASK) {
            DOWN, POINTER_DOWN -> listOf(TouchOp(0, ids[actionIndex], xs[actionIndex], ys[actionIndex]))
            UP, POINTER_UP -> listOf(TouchOp(1, ids[actionIndex], xs[actionIndex], ys[actionIndex]))
            MOVE -> List(n) { TouchOp(2, ids[it], xs[it], ys[it]) }
            CANCEL -> List(n) { TouchOp(3, ids[it], xs[it], ys[it]) }
            else -> emptyList()
        }
    }
}
