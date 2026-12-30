package dev.voidcraft.adapter.fabric.client.tractor.look;

/**
 * What the shader is told of a corner's material, packed into the colour and the two texture numbers a vertex of the
 * game's own format has. Pure.
 *
 * <p>A lamp gives its own light's colour, with 1 in the fourth number when it takes the light of the moment instead,
 * and how strong it is in the second texture number. Everything else gives the root of its own colour, which keeps the
 * dark paints apart in eight bits, and how much it is metal. The first texture number is how rough it is.
 *
 * @param red 0 to 1
 * @param green 0 to 1
 * @param blue 0 to 1
 * @param fourth metal, or whether a lamp takes the colour of the moment
 * @param rough 0 mirror to 1 chalk
 * @param lamp how strong its light is, 0 for what gives none
 */
record EmitterMesh(float red, float green, float blue, float fourth, float rough, float lamp) {

    static EmitterMesh of(EmitterModel.Material material) {
        float[] light = material.light();
        float most = Math.max(light[0], Math.max(light[1], light[2]));
        if (most > 0.0f) {
            return new EmitterMesh(light[0] / most, light[1] / most, light[2] / most,
                    material.takesColour() ? 1.0f : 0.0f, material.rough(), most);
        }
        float[] own = material.colour();
        return new EmitterMesh((float) Math.sqrt(own[0]), (float) Math.sqrt(own[1]), (float) Math.sqrt(own[2]),
                material.metal(), material.rough(), 0.0f);
    }
}
