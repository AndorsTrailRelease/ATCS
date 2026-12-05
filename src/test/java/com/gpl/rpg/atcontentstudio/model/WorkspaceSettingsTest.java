package com.gpl.rpg.atcontentstudio.model;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WorkspaceSettingsTest {

    @Test
    public void createWorldFilesOnSaveDefaultsOnAndPersists() throws Exception {
        Path tempRoot = Files.createTempDirectory("atcs-workspace-settings");
        File workspaceRoot = tempRoot.resolve("workspace").toFile();
        workspaceRoot.mkdirs();

        Workspace workspace = new Workspace(workspaceRoot);
        assertTrue(Workspace.isValidWorkspaceRoot(workspaceRoot));
        assertTrue(workspace.settings.createWorldFilesOnWorldmapSave.getCurrentValue());

        workspace.settings.createWorldFilesOnWorldmapSave.setCurrentValue(false);
        workspace.settings.save();

        Workspace restoredWorkspace = new Workspace(workspaceRoot);
        assertFalse(restoredWorkspace.settings.createWorldFilesOnWorldmapSave.getCurrentValue());
    }

    @Test
    public void isValidWorkspaceRootRejectsEmptyMalformedAndNonObjectJson() throws Exception {
        Path workspaceRoot = Files.createTempDirectory("atcs-invalid-workspace");
        Path settingsFile = workspaceRoot.resolve(Workspace.WS_SETTINGS_FILE_JSON);

        Files.writeString(settingsFile, "");
        assertFalse(Workspace.isValidWorkspaceRoot(workspaceRoot.toFile()));

        Files.writeString(settingsFile, "{");
        assertFalse(Workspace.isValidWorkspaceRoot(workspaceRoot.toFile()));

        Files.writeString(settingsFile, "[]");
        assertFalse(Workspace.isValidWorkspaceRoot(workspaceRoot.toFile()));

        Files.writeString(settingsFile, "{\"serialVersionUID\":7938633033601384956,\"preferences\":\"invalid\"}");
        assertFalse(Workspace.isValidWorkspaceRoot(workspaceRoot.toFile()));
    }
}
