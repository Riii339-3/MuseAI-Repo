package io.github.riiimc.createnucleartech.content.bomb;

/**
 * The five escalation steps of the mod's ordnance.
 */
public enum NukeStage {

    CONVENTIONAL("explosive_charge", 6.0f, 24.0f, 0.0f, 0),
    MK1("nuke_mk1", 14.0f, 70.0f, 12.0f, 180),
    MK2("nuke_mk2", 22.0f, 130.0f, 26.0f, 300),
    FISSION("custom_nuke_fission", 27.0f, 170.0f, 32.0f, 360),
    THERMONUCLEAR("custom_nuke_thermonuclear", 34.0f, 260.0f, 45.0f, 480),
    SCHRABIDIUM("custom_nuke_schrabidium", 48.0f, 480.0f, 90.0f, 900);

    private final String id;
    private final float radius;
    private final float damage;
    private final float radiation;
    private final int radiationSeconds;

    NukeStage(String id, float radius, float damage, float radiation, int radiationSeconds) {
        this.id = id;
        this.radius = radius;
        this.damage = damage;
        this.radiation = radiation;
        this.radiationSeconds = radiationSeconds;
    }

    public String getId() {
        return id;
    }

    public float getRadius() {
        return radius;
    }

    public float getDamage() {
        return damage;
    }

    public float getRadiation() {
        return radiation;
    }

    public int getRadiationSeconds() {
        return radiationSeconds;
    }

    public static NukeStage byId(String id) {
        for (NukeStage stage : values()) {
            if (stage.id.equals(id)) {
                return stage;
            }
        }
        return CONVENTIONAL;
    }
}
