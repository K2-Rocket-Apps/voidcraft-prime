package dev.voidcraft.model.automation;

/**
 * Why a follow through warp is not made, or what it found (ADR-0187 D18), in the console's words. None of them names
 * the target's route, destination or orders. Wire order: new values go last.
 */
public enum WarpFollowWhy {
    NONE(""),
    SWITCHED_OFF("her crew switched following through warp off at the Automation Console"),
    FLEET_BATTLE("a Fleet Battle holds her: no ship of a match goes to warp"),
    NO_SCANNER("no warp scanner aboard reads where she went"),
    SCANNER_DESTROYED("her warp scanner is destroyed, so nothing aboard reads where she went"),
    SCANNER_DAMAGED("her warp scanner is damaged, so nothing aboard reads where she went"),
    SCANNER_UNPOWERED("her warp scanner has no power, so nothing aboard reads where she went"),
    SCANNER_HOT("her own hot coils drown out her warp scanner"),
    LANE_NOT_READ("her warp scanner reads the field but not its lane: a capital warp scanner or better reads it"),
    NOT_FASTER("her warp is as fast as ours, so she cannot be caught"),
    NO_CHARGE("the drive cannot charge"),
    DRIVE_REFUSED("the drive refused"),
    SHE_STAYED("her field collapsed and she stayed: the drive was stood down"),
    STOOD_DOWN("the drive was stood down"),
    CHASE_FAILED("the chase failed"),
    NOT_FOUND("she was not found at the end of her lane"),
    BUSY("the drive already has a warp of its own in hand");

    private final String text;

    WarpFollowWhy(String text) {
        this.text = text;
    }

    /** @return the words */
    public String text() {
        return text;
    }
}
