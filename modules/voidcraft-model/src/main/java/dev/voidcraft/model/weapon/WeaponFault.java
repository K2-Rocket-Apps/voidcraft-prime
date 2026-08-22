package dev.voidcraft.model.weapon;

import java.util.Objects;

/**
 * @param code the named reason
 * @param detail a human-readable detail, never used for control flow
 */
public record WeaponFault(WeaponFaultCode code, String detail) {

    public WeaponFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(detail, "detail");
    }
}
