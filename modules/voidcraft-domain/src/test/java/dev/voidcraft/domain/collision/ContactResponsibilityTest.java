package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.damage.ContactSource.Responsibility;
import org.junit.jupiter.api.Test;

class ContactResponsibilityTest {
    @Test
    void sharesOfTheClosingSpeedDecideWhoDroveTheContact() {
        assertEquals(Responsibility.TARGET, ContactResponsibility.of(40, 0));
        assertEquals(Responsibility.OTHER, ContactResponsibility.of(0, 40));
        assertEquals(Responsibility.BOTH, ContactResponsibility.of(20, 20));
        assertEquals(Responsibility.BOTH, ContactResponsibility.of(10, 30));
        assertEquals(Responsibility.OTHER, ContactResponsibility.of(9.9, 30.1));
        assertEquals(Responsibility.NEITHER, ContactResponsibility.of(0, 0));
        assertEquals(Responsibility.UNKNOWN, ContactResponsibility.of(Double.NaN, 1));
        assertEquals(Responsibility.UNKNOWN, ContactResponsibility.of(-1, 1));
    }
}
