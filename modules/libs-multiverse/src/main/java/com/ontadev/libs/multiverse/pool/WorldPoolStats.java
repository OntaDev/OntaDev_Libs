package com.ontadev.libs.multiverse.pool;

import lombok.Value;

/** Снимок состояния пула. */
@Value
public class WorldPoolStats {
    int ready;
    int inUse;
    int resetting;
    int creating;
    int deleting;
    int failed;
    int waiting;
    int total;
}
