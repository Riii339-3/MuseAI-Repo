package io.github.riiimc.createnucleartech.machine;

/** Implemented by reactors so that the reactor alarm can read their status. */
public interface IAlarmSource {

    /** 0 = nominal, 1 = warning, 2 = critical (meltdown imminent). */
    int getAlarmLevel();

    /** Short status used by the alarm / goggles. */
    String getStatusKey();

    /** RAD/s emitted by this machine (0 when idle). */
    default float getEmission() {
        return 0.0f;
    }
}
