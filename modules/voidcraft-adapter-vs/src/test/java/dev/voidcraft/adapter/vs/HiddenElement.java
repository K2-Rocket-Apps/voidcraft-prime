package dev.voidcraft.adapter.vs;

/**
 * The element of {@link HiddenElementController}'s queue. A test loads that controller through a loader that
 * cannot see this class, which is how the field scan meets a type that is not there.
 */
final class HiddenElement {
}
