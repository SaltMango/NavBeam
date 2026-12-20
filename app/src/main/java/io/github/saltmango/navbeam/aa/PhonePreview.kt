package io.github.saltmango.navbeam.aa

/**
 * Links the Android Auto preview surface on the phone to the active compositor.
 * The surface is typed as `Any` so the link stays JVM-testable.
 */
object PhonePreview {
    data class Shown(val surface: Any, val width: Int, val height: Int)

    private var shown: Shown? = null
    private var target: ((Shown?) -> Unit)? = null

    internal val attachedForTest: ((Shown?) -> Unit)? get() = target

    @Synchronized
    fun show(surface: Any, width: Int, height: Int) {
        shown = Shown(surface, width, height)
        target?.invoke(shown)
    }

    @Synchronized
    fun hide() {
        shown = null
        target?.invoke(null)
    }

    @Synchronized
    fun attach(target: (Shown?) -> Unit) {
        this.target = target
        target(shown)
    }

    @Synchronized
    fun detach(target: (Shown?) -> Unit) {
        if (this.target === target) this.target = null
    }
}
