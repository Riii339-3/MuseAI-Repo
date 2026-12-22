package net.minecraft.server.level;

/** Not public: its public methods must still show up on ServerPlayer. */
abstract class Player {
    private float health = 20;

    public float getHealth() {
        return health;
    }

    public void setHealth(float health) {
        this.health = health;
    }
}
