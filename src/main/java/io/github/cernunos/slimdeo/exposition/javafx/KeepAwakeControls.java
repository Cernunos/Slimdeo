// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Region;
import io.github.cernunos.slimdeo.application.KeepAwake;

/** Allows opting in before work and reports the state of the request beside progress. */
final class KeepAwakeControls {
    private final Messages messages;
    private final CheckBox preference;
    private final Label status = new Label();
    private final String idleStatus;

    KeepAwakeControls(Messages messages, boolean enabled, boolean mayDeferLock) {
        this.messages = messages;
        idleStatus = mayDeferLock ? messages.text("awake.gnomeHelp") : "";
        preference = new CheckBox(messages.text("awake.option"));
        preference.setId("batch-keep-awake");
        preference.setMinWidth(Region.USE_PREF_SIZE);
        preference.setSelected(enabled);
        if (mayDeferLock) {
            preference.setAccessibleHelp(idleStatus);
            preference.setTooltip(new Tooltip(idleStatus));
        }

        status.setId("batch-keep-awake-status");
        status.setText(idleStatus);
        status.setWrapText(true);
        status.setMinWidth(0);
        status.setMinHeight(Region.USE_PREF_SIZE);
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        status.managedProperty().bind(status.visibleProperty());
    }

    CheckBox preference() {
        return preference;
    }

    Label status() {
        return status;
    }

    void show(KeepAwake.Status state) {
        status.setText(switch (state) {
            case INACTIVE -> idleStatus;
            case ACTIVE -> messages.text("awake.active");
            case UNAVAILABLE -> messages.text("awake.unavailable");
        });
    }

    void preferenceUnavailable() {
        status.setText(messages.text("awake.preferenceUnavailable"));
    }
}
