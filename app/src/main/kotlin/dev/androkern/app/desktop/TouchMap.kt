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
    fun ops(
        action: Int, actionIndex: Int, ids: IntArray, xs: FloatArray, ys: FloatArray,
        /** Tool type per pointer ([TOOL_PALM] pointers are dropped); null = all fingers. */
        tools: IntArray? = null,
        /** MotionEvent.FLAG_CANCELED: a lift that is really a cancel (palm or accidental touch the system rejected). */
        canceled: Boolean = false,
    ): List<TouchOp> {
        val n = ids.size
        fun palm(i: Int) = tools != null && i < tools.size && tools[i] == TOOL_PALM
        val a = action and MASK
        if ((a == DOWN || a == POINTER_DOWN || a == UP || a == POINTER_UP) && actionIndex !in 0 until n) return emptyList()
        return when (a) {
            DOWN, POINTER_DOWN -> if (palm(actionIndex)) emptyList() else listOf(TouchOp(0, ids[actionIndex], xs[actionIndex], ys[actionIndex]))
            UP, POINTER_UP -> when {
                palm(actionIndex) -> emptyList()
                canceled -> listOf(TouchOp(3, ids[actionIndex], xs[actionIndex], ys[actionIndex]))
                else -> listOf(TouchOp(1, ids[actionIndex], xs[actionIndex], ys[actionIndex]))
            }
            MOVE -> (0 until n).filter { !palm(it) }.map { TouchOp(2, ids[it], xs[it], ys[it]) }
            CANCEL -> List(n) { TouchOp(3, ids[it], xs[it], ys[it]) }
            else -> emptyList()
        }
    }

    /** android.view.MotionEvent.TOOL_TYPE_PALM (API 29). */
    const val TOOL_PALM = 5
}
