package dev.icode.mobile.domain

/** A free model's limit, by what its provider says: no fault, and nothing to repair. It opens again by itself. */
object FreeLimit {
    fun reached(message: String?): Boolean {
        val said = message?.lowercase() ?: return false
        return SAYS.any { it in said }
    }

    private val SAYS = listOf("shared free pool", "freeusagelimiterror", "free usage limit reached")
}
