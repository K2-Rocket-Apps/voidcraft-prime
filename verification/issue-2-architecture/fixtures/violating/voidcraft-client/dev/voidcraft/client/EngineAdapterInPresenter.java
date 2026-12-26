// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a presentation class that names the ship engine's adapter, which its module may not reach at all.
package dev.voidcraft.client;

import dev.voidcraft.adapter.vs.client.ServerTypeInClientAdapter;

public final class EngineAdapterInPresenter {

    private ServerTypeInClientAdapter ships;
}
