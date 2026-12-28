package com.groupexp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared mod identity constants used by every loader-specific entry point and by the common module.
 */
public final class Constants {

    public static final String MOD_ID = "groupexp";
    public static final String MOD_NAME = "Group Experience";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_NAME);

    private Constants() {
    }
}
