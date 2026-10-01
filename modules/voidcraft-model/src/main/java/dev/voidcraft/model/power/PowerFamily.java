package dev.voidcraft.model.power;

/**
 * The three things a Helm's power distribution divides her reactors' attention between (task #35, ADR-0098).
 */
public enum PowerFamily {

    /** Her thrusters and engines: how hard the stick may push her, and above balanced their rated thrust. */
    ENGINES,

    /** Her shield emitters: how fast her faces recharge. */
    SHIELDS,

    /** Her weapon mounts and launchers: how fast they charge. */
    WEAPONS
}
