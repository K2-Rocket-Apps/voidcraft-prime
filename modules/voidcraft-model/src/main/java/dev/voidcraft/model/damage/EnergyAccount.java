package dev.voidcraft.model.damage;

/**
 * Exact integer energy ledger for one resolved hit.
 *
 * <p>Two identities hold:
 *
 * <pre>{@code
 * incoming == shieldAbsorbed + fieldAbsorbed + residual
 * residual == armorSpent + toughnessSpent + leftoverExit + stopped + personnelAbsorbed
 * }</pre>
 *
 * <p>{@code bypassed} is the portion of incoming that skipped the shield and is already counted
 * inside {@code residual} or {@code fieldAbsorbed}. It is provenance, not an addend on the first
 * identity.
 *
 * <p>{@code fieldAbsorbed} is what a hull field took after the shield and before the blocks
 * (Issue #548, ADR-0148): a polarized hull section, or an emergency breach field the hit struck.
 * It is zero on every hit that met no hull field, and every account built before hull fields
 * existed reads as zero through the eight-term constructor.
 *
 * @param incoming energy the hit carried
 * @param shieldAbsorbed energy the shield stage removed
 * @param bypassed energy that skipped the shield
 * @param residual energy that reached hull
 * @param armorSpent energy spent on armor class
 * @param toughnessSpent energy spent removing integrity
 * @param leftoverExit energy that left the far side of the walk
 * @param stopped energy that remained in an undestroyed cell
 * @param fieldAbsorbed energy a hull field removed after the shield and before the blocks
 * @param personnelAbsorbed energy living bodies inside the walk stopped (ADR-0149): crew in a room the ray crossed
 *     after it broke through. Zero on every account built before bodies were counted.
 */
public record EnergyAccount(
        int incoming,
        int shieldAbsorbed,
        int bypassed,
        int residual,
        int armorSpent,
        int toughnessSpent,
        int leftoverExit,
        int stopped,
        int fieldAbsorbed,
        int personnelAbsorbed) {

    public EnergyAccount {
        if (incoming < 0 || shieldAbsorbed < 0 || bypassed < 0 || residual < 0
                || armorSpent < 0 || toughnessSpent < 0 || leftoverExit < 0 || stopped < 0
                || fieldAbsorbed < 0 || personnelAbsorbed < 0) {
            throw new IllegalArgumentException("energy terms must not be negative");
        }
        if (incoming != Math.addExact(Math.addExact(shieldAbsorbed, fieldAbsorbed), residual)) {
            throw new IllegalArgumentException(
                    "incoming " + incoming + " != absorbed " + shieldAbsorbed
                            + " + field " + fieldAbsorbed + " + residual " + residual);
        }
        int hull = Math.addExact(Math.addExact(
                Math.addExact(armorSpent, toughnessSpent),
                Math.addExact(leftoverExit, stopped)), personnelAbsorbed);
        if (residual != hull) {
            throw new IllegalArgumentException(
                    "residual " + residual + " != hull spend " + hull);
        }
        if (bypassed > incoming) {
            throw new IllegalArgumentException("bypassed " + bypassed + " exceeds incoming " + incoming);
        }
    }

    /**
     * An account that met no hull field: the shape every account had before ADR-0148.
     *
     * @param incoming energy the hit carried
     * @param shieldAbsorbed energy the shield stage removed
     * @param bypassed energy that skipped the shield
     * @param residual energy that reached hull
     * @param armorSpent energy spent on armor class
     * @param toughnessSpent energy spent removing integrity
     * @param leftoverExit energy that left the far side of the walk
     * @param stopped energy that remained in an undestroyed cell
     */
    public EnergyAccount(
            int incoming,
            int shieldAbsorbed,
            int bypassed,
            int residual,
            int armorSpent,
            int toughnessSpent,
            int leftoverExit,
            int stopped) {
        this(incoming, shieldAbsorbed, bypassed, residual, armorSpent, toughnessSpent, leftoverExit,
                stopped, 0, 0);
    }

    /**
     * An account with no bodies inside the walk: the shape every account had before ADR-0149.
     *
     * @param incoming energy the hit carried
     * @param shieldAbsorbed energy the shield stage removed
     * @param bypassed energy that skipped the shield
     * @param residual energy that reached hull
     * @param armorSpent energy spent on armor class
     * @param toughnessSpent energy spent on integrity
     * @param leftoverExit energy that left the far side of the walk
     * @param stopped energy that remained in an undestroyed cell
     * @param fieldAbsorbed energy a hull field removed
     */
    public EnergyAccount(
            int incoming,
            int shieldAbsorbed,
            int bypassed,
            int residual,
            int armorSpent,
            int toughnessSpent,
            int leftoverExit,
            int stopped,
            int fieldAbsorbed) {
        this(incoming, shieldAbsorbed, bypassed, residual, armorSpent, toughnessSpent, leftoverExit,
                stopped, fieldAbsorbed, 0);
    }

    /**
     * Split incoming across a shield absorb cap and a bypass permille.
     *
     * @param incoming total energy
     * @param absorbCap maximum the shield may take this tick, at least zero
     * @param bypassPermille thousandths of incoming that skip the shield, 0..1000
     * @return an account whose leftoverExit still holds residual until hull spend is filled
     */
    public static EnergyAccount afterShield(int incoming, int absorbCap, int bypassPermille) {
        if (incoming < 0 || absorbCap < 0) {
            throw new IllegalArgumentException("incoming and absorb cap must not be negative");
        }
        if (bypassPermille < 0 || bypassPermille > 1000) {
            throw new IllegalArgumentException(
                    "bypass permille must be 0..1000, got " + bypassPermille);
        }
        int bypassed = (int) ((long) incoming * bypassPermille / 1000L);
        int intoShield = incoming - bypassed;
        int absorbed = Math.min(intoShield, absorbCap);
        int residual = bypassed + (intoShield - absorbed);
        return new EnergyAccount(incoming, absorbed, bypassed, residual, 0, 0, residual, 0);
    }

    /**
     * This account after a hull field took up to {@code fieldCap} of what reached the hull
     * (ADR-0148). Only an account whose hull spend is not yet filled in may be given one.
     *
     * @param fieldCap the most the hull field may take, at least zero
     * @return the account with {@code fieldAbsorbed} set and {@code residual} reduced by it
     */
    public EnergyAccount withField(int fieldCap) {
        if (fieldCap < 0) {
            throw new IllegalArgumentException("field cap must not be negative, got " + fieldCap);
        }
        if (armorSpent != 0 || toughnessSpent != 0 || stopped != 0 || personnelAbsorbed != 0
                || leftoverExit != residual) {
            throw new IllegalStateException("a hull field is applied before the hull spend");
        }
        int taken = Math.min(fieldCap, residual);
        int left = residual - taken;
        return new EnergyAccount(incoming, shieldAbsorbed, bypassed, left, 0, 0, left, 0,
                Math.addExact(fieldAbsorbed, taken), 0);
    }

    /**
     * This account with hull spend filled in. Residual is unchanged.
     *
     * @param armor energy spent on armor
     * @param toughness energy spent on integrity
     * @param leftover energy that exited
     * @param stopped energy that remained in an undestroyed cell
     * @return the completed account
     */
    public EnergyAccount withHull(int armor, int toughness, int leftover, int stopped) {
        return withHull(armor, toughness, leftover, stopped, 0);
    }

    /**
     * This account with hull spend and the bodies inside the walk filled in (ADR-0149). Residual is unchanged.
     *
     * @param armor energy spent on armor
     * @param toughness energy spent on integrity
     * @param leftover energy that exited
     * @param stopped energy that remained in an undestroyed cell
     * @param personnel energy living bodies inside the walk stopped
     * @return the completed account
     */
    public EnergyAccount withHull(int armor, int toughness, int leftover, int stopped, int personnel) {
        return new EnergyAccount(
                incoming, shieldAbsorbed, bypassed, residual, armor, toughness, leftover, stopped,
                fieldAbsorbed, personnel);
    }
}
