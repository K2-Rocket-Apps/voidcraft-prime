// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a fully qualified Kotlin top-level function call. Valkyrien
// Skies publishes a Kotlin API, so a leak need not look like a class name.
package dev.voidcraft.domain.kotlinapi

class KotlinTopLevelLeak {

    fun leak(level: Any): Any? {
        return org.valkyrienskies.mod.common.getShipManagingPos(level, 0, 0, 0)
    }
}
