package dev.voidcraft.model.damage;

/**
 * Exact integer energy ledger for one resolved hit.
 *
 * <p>Two identities hold:
 *
 * <pre>{@code
 * incoming == shieldAbsorbed + residual
 * residual == armorSpent + toughnessSpent + leftoverExit + stopped
 * }</pre>
 *
 * <p>{@code bypassed} is the portion of incoming that skipped the shield and is already counted
 * inside {@code residual}. It is provenance, not a third addend on the first identity.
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
public record EnergyAccount(
        int incoming,
        int shieldAbsorbed,
        int bypassed,
        int residual,
        int armorSpent,
        int toughnessSpent,
        int leftoverExit,
        int stopped) {

    public EnergyAccount {
        if (incoming < 0 || shieldAbsorbed < 0 || bypassed < 0 || residual < 0
                || armorSpent < 0 || toughnessSpent < 0 || leftoverExit < 0 || stopped < 0) {
            throw new IllegalArgumentException("energy terms must not be negative");
        }
        if (incoming != Math.addExact(shieldAbsorbed, residual)) {
            throw new IllegalArgumentException(
                    "incoming " + incoming + " != absorbed " + shieldAbsorbed
                            + " + residual " + residual);
        }
        int hull = Math.addExact(
                Math.addExact(armorSpent, toughnessSpent),
                Math.addExact(leftoverExit, stopped));
        if (residual != hull) {
            throw new IllegalArgumentException(
                    "residual " + residual + " != hull spend " + hull);
        }
        if (bypassed > incoming) {
            throw new IllegalArgumentException("bypassed " + bypassed + " exceeds incoming " + incoming);
        }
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
     * This account with hull spend filled in. Residual is unchanged.
     *
     * @param armor energy spent on armor
     * @param toughness energy spent on integrity
     * @param leftover energy that exited
     * @param stopped energy that remained in an undestroyed cell
     * @return the completed account
     */
    public EnergyAccount withHull(int armor, int toughness, int leftover, int stopped) {
        return new EnergyAccount(
                incoming, shieldAbsorbed, bypassed, residual, armor, toughness, leftover, stopped);
    }
}
