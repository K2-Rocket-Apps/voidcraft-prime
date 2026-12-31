// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a renderer that holds the ship engine's adapter instead of asking the one client binding.
package dev.voidcraft.adapter.fabric.client;

import dev.voidcraft.adapter.vs.client.ServerTypeInClientAdapter;

public final class EngineAdapterInRenderer {

    private ServerTypeInClientAdapter ships;
}
