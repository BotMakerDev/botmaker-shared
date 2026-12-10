// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import java.util.Arrays;

/** The steps of {@link ReferenceBuild#build}, in order: what its progress says it is doing. */
public enum BuildStep {
    SMALLER_DATA_DISK("smaller-data-disk",
            "This PC has too little free space for the full data disk: the device gets a smaller one"),
    FETCH_EMULATOR("fetch-emulator", "Getting the emulator the reference runs on"),
    INSTALL_IMAGE("install-image", "Installing the system image"),
    CREATE_AVD("create-avd", "Creating the virtual device"),
    COLD_BOOT("cold-boot", "Starting it for the first time"),
    APPLY_SETTINGS("apply-settings", "Setting the reference's values"),
    FIRST_RUN("first-run", "Closing first-run prompts"),
    UPDATE_PLAY("update-play", "Updating Google Play"),
    READ_BACK("read-back", "Reading every value back"),
    QUIET_DOWN("quiet-down", "Letting the device finish its first-boot work"),
    SAVE_SNAPSHOT("save-snapshot", "Saving the reference snapshot"),
    WRITE_FINGERPRINT("write-fingerprint", "Keeping what the snapshot holds"),
    UNKNOWN("unknown", "Unknown step");

    private final String id;
    private final String displayName;

    BuildStep(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public static BuildStep fromId(String id) {
        return Arrays.stream(values()).filter(step -> step != UNKNOWN && step.id.equals(id)).findFirst()
                .orElse(UNKNOWN);
    }
}
