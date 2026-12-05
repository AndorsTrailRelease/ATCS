package com.gpl.rpg.atcontentstudio.model;

import com.gpl.rpg.atcontentstudio.ATContentStudio;
import com.gpl.rpg.atcontentstudio.Notification;
import com.gpl.rpg.atcontentstudio.io.JsonSerializable;
import com.gpl.rpg.atcontentstudio.io.SettingsSave;
import com.gpl.rpg.atcontentstudio.model.GameSource.Type;
import com.gpl.rpg.atcontentstudio.model.gamedata.GameDataSet;
import com.gpl.rpg.atcontentstudio.ui.ProjectsTree.ProjectsTreeModel;
import com.gpl.rpg.atcontentstudio.ui.WorkerDialog;
import com.gpl.rpg.atcontentstudio.utils.FileUtils;
import org.jsoup.SerializationException;

import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.io.*;
import java.nio.file.Files;
import java.util.List;
import java.util.*;
import java.util.regex.Pattern;

public class Workspace implements ProjectTreeNode, Serializable, JsonSerializable {

    private static final long serialVersionUID = 7938633033601384956L;
    private static final Dimension DEFAULT_NEW_WORKSPACE_WINDOW_SIZE = new Dimension(1280, 720);
    private static final int DEFAULT_NEW_WORKSPACE_TOP_DOWN_SPLIT = 600;
    private static final int DEFAULT_NEW_WORKSPACE_LEFT_RIGHT_SPLIT = 200;
    public static final String WS_SETTINGS_FILE = ".workspace";
    public static final String WS_SETTINGS_FILE_JSON = ".workspace.json";

    public static Workspace activeWorkspace;
    private static final Pattern INVALID_PROJECT_NAME_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
    private static final Pattern RESERVED_WINDOWS_NAME = Pattern.compile("(?i)^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?$");

    public Preferences preferences = new Preferences();
    public File baseFolder;
    public File settingsFile;
    public transient WorkspaceSettings settings;
    public transient List<ProjectTreeNode> projects = new ArrayList<ProjectTreeNode>();
    public Set<String> projectsName = new HashSet<String>();
    public Map<String, Boolean> projectsOpenByName = new HashMap<String, Boolean>();
    public Set<File> knownMapSourcesFolders = new HashSet<File>();

    public transient ProjectsTreeModel projectsTreeModel = null;

    public Workspace(File workspaceRoot) {
        boolean freshWorkspace = false;
        baseFolder = workspaceRoot;
        if (!workspaceRoot.exists()) {
            try {
                workspaceRoot.mkdir();
            } catch (SecurityException e) {
                Notification.addError("Error creating workspace directory: "
                                              + e.getMessage());
                e.printStackTrace();
            }
        }
        settings = new WorkspaceSettings(this);
        settingsFile = new File(workspaceRoot, WS_SETTINGS_FILE_JSON);
        if (!settingsFile.exists()) {
            try {
                settingsFile.createNewFile();
                freshWorkspace = true;
                applyDefaultPreferencesForNewWorkspace();
            } catch (IOException e) {
                Notification.addError("Error creating workspace datafile: "
                                              + e.getMessage());
                e.printStackTrace();
            }
            Notification.addSuccess("New workspace created: "
                                            + workspaceRoot.getAbsolutePath());
        }
        if (freshWorkspace)
            save();
    }

    private void applyDefaultPreferencesForNewWorkspace() {
        preferences.windowSize = new Dimension(DEFAULT_NEW_WORKSPACE_WINDOW_SIZE);
        preferences.splittersPositions.put("StudioFrame.topDown", DEFAULT_NEW_WORKSPACE_TOP_DOWN_SPLIT);
        preferences.splittersPositions.put("StudioFrame.leftRight", DEFAULT_NEW_WORKSPACE_LEFT_RIGHT_SPLIT);
    }

    @Override
    public Map toMap() {
        Map map = new HashMap();
        map.put("serialVersionUID", serialVersionUID);
        map.put("preferences", preferences.toMap());
        map.put("projectsName", (new ArrayList<String>(projectsName)));
        map.put("projectsOpenByName", projectsOpenByName);
        List<String> l = new ArrayList<>(knownMapSourcesFolders.size());
        for (File f: knownMapSourcesFolders){
            l.add(f.getPath());
        }
        map.put("knownMapSourcesFolders", l);
        return map;
    }

    @Override
    public void fromMap(Map map) {
        // Make this robust
        Object serialVersion = map.get("serialVersionUID");
        long loadedSerialVersion;
        if (serialVersion instanceof Number) {
            loadedSerialVersion = ((Number) serialVersion).longValue();
        } else if (serialVersion != null) {
            loadedSerialVersion = Long.parseLong(serialVersion.toString());
        } else {
            throw new SerializationException("missing serialVersionUID");
        }
        if (serialVersionUID != loadedSerialVersion){
            throw new SerializationException("wrong serialVersionUID");
        }

        preferences.fromMap((Map) map.get("preferences"));

        projectsName = new HashSet<>((List<String>) map.getOrDefault("projectsName", new HashSet<String>()));

        projectsOpenByName = (Map<String, Boolean>) map.getOrDefault("projectsOpenByName", new HashMap<String, Boolean>() );

        List<String> knownMapSourcesFolders1 = (List<String>) map.getOrDefault("knownMapSourcesFolders", new ArrayList<String>());
        knownMapSourcesFolders = new HashSet<>();
        if (knownMapSourcesFolders1 != null){
            int size = knownMapSourcesFolders1.size();
            for (String path: knownMapSourcesFolders1) {
                //TODO: catch invalid paths...?
                knownMapSourcesFolders.add(new File(path));
            }
        }

    }

    public static void setActive(File workspaceRoot) {
        Workspace w;
        File f2 = new File(workspaceRoot, WS_SETTINGS_FILE_JSON);
        if (f2.exists()) {
            w = loadWorkspaceFromJson(workspaceRoot, f2);
            w.refreshTransients();
        } else {
            Notification.addInfo("Could not find json workspace file. Checking for binary file");
            File f = new File(workspaceRoot, WS_SETTINGS_FILE);
            if (!workspaceRoot.exists() || !f.exists()) {
                w = new Workspace(workspaceRoot);
            } else {
                w = (Workspace) SettingsSave.loadInstance(f, "Workspace");
                if (w == null) {
                    w = new Workspace(workspaceRoot);
                } else {
                    w.settingsFile = f2;
                    w.baseFolder = workspaceRoot;
                    Notification.addInfo("Switched workspace to json format.");
                    w.refreshTransients();
                }
                w.save();
            }
        }
        activeWorkspace = w;
    }

    public static boolean isValidWorkspaceRoot(File workspaceRoot) {
        if (workspaceRoot == null || !workspaceRoot.isDirectory()) {
            return false;
        }

        File jsonSettingsFile = new File(workspaceRoot, WS_SETTINGS_FILE_JSON);
        if (jsonSettingsFile.exists()) {
            try {
                readWorkspaceJson(jsonSettingsFile);
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }

        return new File(workspaceRoot, WS_SETTINGS_FILE).isFile();
    }

    private static Workspace loadWorkspaceFromJson(File workspaceRoot, File settingsFile) {
        Workspace w = new Workspace(workspaceRoot);
        Map<?, ?> json = readWorkspaceJson(settingsFile);
        w.fromMap(json);
        return w;
    }

    private static Map<?, ?> readWorkspaceJson(File settingsFile) {
        Map<?, ?> json = FileUtils.mapFromJsonFile(settingsFile);
        Object serialVersion = json.get("serialVersionUID");
        long loadedSerialVersion;
        if (serialVersion instanceof Number) {
            loadedSerialVersion = ((Number) serialVersion).longValue();
        } else if (serialVersion != null) {
            try {
                loadedSerialVersion = Long.parseLong(serialVersion.toString());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Workspace settings contain an invalid serialVersionUID.", e);
            }
        } else {
            throw new IllegalArgumentException("Workspace settings are missing serialVersionUID.");
        }
        if (serialVersionUID != loadedSerialVersion) {
            throw new IllegalArgumentException("Workspace settings use an unsupported serialVersionUID.");
        }

        Object preferencesMap = json.get("preferences");
        if (preferencesMap != null && !(preferencesMap instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Workspace settings contain invalid preferences.");
        }
        try {
            new Preferences().fromMap((Map<?, ?>) preferencesMap);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Workspace settings contain invalid preferences.", e);
        }

        Object projectNames = json.get("projectsName");
        if (projectNames != null && !(projectNames instanceof List<?>)) {
            throw new IllegalArgumentException("Workspace settings contain invalid project names.");
        }
        if (projectNames instanceof List<?> names) {
            for (Object projectName : names) {
                if (!(projectName instanceof String)) {
                    throw new IllegalArgumentException("Workspace settings contain an invalid project name.");
                }
            }
        }

        Object projectsOpen = json.get("projectsOpenByName");
        if (projectsOpen != null && !(projectsOpen instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Workspace settings contain invalid project states.");
        }
        if (projectsOpen instanceof Map<?, ?> openProjects) {
            for (Map.Entry<?, ?> entry : openProjects.entrySet()) {
                if (!(entry.getKey() instanceof String) || !(entry.getValue() instanceof Boolean)) {
                    throw new IllegalArgumentException("Workspace settings contain an invalid project state.");
                }
            }
        }
        Object knownMapSourcesFolders = json.get("knownMapSourcesFolders");
        if (knownMapSourcesFolders != null && !(knownMapSourcesFolders instanceof List<?>)) {
            throw new IllegalArgumentException("Workspace settings contain invalid map source folders.");
        }
        if (knownMapSourcesFolders instanceof List<?> folders) {
            for (Object folder : folders) {
                if (!(folder instanceof String)) {
                    throw new IllegalArgumentException("Workspace settings contain an invalid map source folder.");
                }
            }
        }
        return json;
    }

    public static void saveActive() {
        activeWorkspace.save();
    }

    public void save() {
        settings.save();
        FileUtils.writeStringToFile(FileUtils.toJsonString(this), settingsFile, "Workspace");
    }

    @Override
    public Enumeration<ProjectTreeNode> children() {
        return Collections.enumeration(projects);
    }

    @Override
    public boolean getAllowsChildren() {
        return true;
    }

    @Override
    public TreeNode getChildAt(int arg0) {
        return projects.get(arg0);
    }

    @Override
    public int getChildCount() {
        return projects.size();
    }

    @Override
    public int getIndex(TreeNode arg0) {
        return projects.indexOf(arg0);
    }

    @Override
    public TreeNode getParent() {
        return null;
    }

    @Override
    public boolean isLeaf() {
        return false;
    }

    @Override
    /**
     * Notifies the tree model that workspace children were added.
     * A root-level change triggers a full structure refresh so the sorted cache
     * cannot go stale after the backing project list is rebuilt.
     */
    public void childrenAdded(List<ProjectTreeNode> path) {
        path.addFirst(this);
        if (projectsTreeModel != null) {
            if (path.size() == 1) {
                projectsTreeModel.refreshTreeStructure();
                return;
            }
            projectsTreeModel.insertNode(new TreePath(path.toArray()));
        }
    }

    @Override
    /**
     * Notifies the tree model that workspace children changed.
     * Root-level changes rebuild the full tree structure; deeper changes are
     * forwarded one level at a time so sorted positions stay in sync.
     */
    public void childrenChanged(List<ProjectTreeNode> path) {
        path.addFirst(this);
        ProjectTreeNode last = path.getLast();
        if (projectsTreeModel != null) {
            if (path.size() == 1) {
                projectsTreeModel.refreshTreeStructure();
                return;
            }
            while (path.size() > 1) {
                projectsTreeModel.changeNode(new TreePath(path.toArray()));
                path.removeLast();
            }

        }
        ATContentStudio.frame.editorChanged(last);
    }

    @Override
    /**
     * Notifies the tree model that workspace children were removed.
     * A root-level change invalidates the entire tree model because the backing
     * project list may have been replaced wholesale.
     */
    public void childrenRemoved(List<ProjectTreeNode> path) {
        path.addFirst(this);
        if (projectsTreeModel != null) {
            if (path.size() == 1) {
                projectsTreeModel.refreshTreeStructure();
                return;
            }
            projectsTreeModel.removeNode(new TreePath(path.toArray()));
        }
    }

    @Override
    public void notifyCreated() {
        childrenAdded(new ArrayList<ProjectTreeNode>());
        for (ProjectTreeNode node : projects) {
            if (node != null)
                node.notifyCreated();
        }
    }

    @Override
    public String getDesc() {
        return "Workspace: " + baseFolder.getAbsolutePath();
    }

    public static void createProject(final String projectName,
                                     final File gameSourceFolder, final Project.ResourceSet sourceSet, final Runnable onFinished) {

        // This is already checked in the creation wizard, but just in case...
        String validationError = getProjectNameValidationError(projectName);
        if (validationError != null) {
            Notification.addError(validationError);
            if(onFinished != null) onFinished.run();
            return;
        }

        if (activeWorkspace.projectsName.contains(projectName)) {
            Notification.addError("A project named %s already exists in this workspace.".formatted(projectName));
            if(onFinished != null) onFinished.run();
            return;
        }

        WorkerDialog.showTaskMessage("Creating project " + projectName + "...",
                                     ATContentStudio.frame, new Runnable() {
                    @Override
                    public void run() {

                        try {
                            Project p = new Project(activeWorkspace, projectName,
                                                    gameSourceFolder, sourceSet);
                            activeWorkspace.projects.add(p);
                            activeWorkspace.projectsName.add(projectName);
                            activeWorkspace.projectsOpenByName.put(projectName,
                                                                   p.open);
                            activeWorkspace.knownMapSourcesFolders
                                    .add(gameSourceFolder);
                            p.notifyCreated();
                            Notification.addSuccess("Project " + projectName
                                                            + " successfully created");
                            saveActive();
                        } finally {
                            if (onFinished != null) onFinished.run();
                        }
                    }
                });
    }

    public static String getProjectNameValidationError(String projectName) {
        if (projectName == null || projectName.isEmpty()) {
            return "Select a project name.";
        }
        if (!projectName.equals(projectName.trim())) {
            return "Project names cannot start or end with spaces.";
        }
        if (INVALID_PROJECT_NAME_CHARS.matcher(projectName).find()) {
            return "Project names can only use filename-safe characters.";
        }
        if (RESERVED_WINDOWS_NAME.matcher(projectName).matches()) {
            return "Project names cannot use reserved Windows device names.";
        }
        return null;
    }

    public static void closeProject(Project p) {
        int index = activeWorkspace.projects.indexOf(p);
        if (index < 0) {
            Notification.addError("Cannot close unknown project " + p.name);
            return;
        }
        p.close();
        ClosedProject cp = new ClosedProject(activeWorkspace, p.name);
        activeWorkspace.projects.set(index, cp);
        activeWorkspace.projectsOpenByName.put(p.name, false);
        cp.notifyCreated();
        saveActive();
    }

    /**
     * Open a closed project (a project defined in the workspace but not yet loaded)
     * @param cp - Handle to the closed project
     * @param onFinished - Callback to run after project open has completed (to clear busy state)
     */
    public static void openProject(final ClosedProject cp, final Runnable onFinished) {

    int index = activeWorkspace.projects.indexOf(cp);
    if (index < 0) {
        Notification.addError("Cannot open unknown project %s".formatted(cp.name));
        if(onFinished != null) onFinished.run();
        return;
    }

    WorkerDialog.showTaskMessage("Opening project " + cp.name + "...", ATContentStudio.frame, () -> {
        try {
            Project p = Project.fromFolder(activeWorkspace, new File(activeWorkspace.baseFolder, cp.name));
            // Check to make sure the project actually opened
            if (p == null) {
                Notification.addError("Failed to open project " + cp.name);
                if(onFinished != null) onFinished.run();
                return;
            }
            p.open();
            activeWorkspace.projects.set(index, p);
            activeWorkspace.projectsOpenByName.put(p.name, true);
            cp.childrenRemoved(new ArrayList<ProjectTreeNode>());
            p.notifyCreated();
            saveActive();
        } finally {
            if(onFinished != null) onFinished.run();
        }
     });
}

    public Project loadProjectByName(String projectName) {
        if (projectName == null) {
            return null;
        }

        for (ProjectTreeNode node : projects) {
            if (node instanceof Project) {
                Project project = (Project) node;
                if (projectName.equals(project.name)) {
                    return project;
                }
            } else if (node instanceof ClosedProject) {
                ClosedProject closedProject = (ClosedProject) node;
                if (projectName.equals(closedProject.name)) {
                    File projectRoot = new File(baseFolder, closedProject.name);
                    return Project.fromFolder(this, projectRoot);
                }
            }
        }

        if (projectsName.contains(projectName)) {
            return Project.fromFolder(this, new File(baseFolder, projectName));
        }

        return null;
    }

    public void refreshTransients() {
        this.settings = new WorkspaceSettings(this);
        this.projects = new ArrayList<ProjectTreeNode>();
        Set<String> projectsFailed = new HashSet<String>();
        for (String projectName : projectsName) {
            if (projectsOpenByName.get(projectName)) {
                File projRoot = new File(this.baseFolder, projectName);
                if (projRoot.exists()) {
                    Project p = Project.fromFolder(this, projRoot);
                    if (p != null) {
                        projects.add(p);
                    } else {
                        Notification
                                .addError("Failed to open project "
                                                  + projectName
                                                  + ". Removing it from workspace (not from filesystem though).");
                        projectsFailed.add(projectName);
                    }
                } else {
                    Notification.addError("Unable to find project "
                                                  + projectName
                                                  + "'s root folder. Removing it from workspace");
                    projectsFailed.add(projectName);
                }
            } else {
                projects.add(new ClosedProject(this, projectName));
            }
        }
        for (String projectName : projectsFailed) {
            projectsName.remove(projectName);
            projectsOpenByName.remove(projectName);
        }
        notifyCreated();
    }

    @Override
    public Project getProject() {
        return null;
    }

    @Override
    public Image getIcon() {
        return null;
    }

    @Override
    public Image getClosedIcon() {
        return null;
    }

    @Override
    public Image getLeafIcon() {
        return null;
    }

    @Override
    public Image getOpenIcon() {
        return null;
    }

    public static void deleteProject(ClosedProject cp, boolean deleteFolder) {
        deleteProject(cp, cp.name, new File(activeWorkspace.baseFolder, cp.name), deleteFolder, "Closed project");
    }

    public static void deleteProject(Project p, boolean deleteFolder) {
        deleteProject(p, p.name, p.baseFolder, deleteFolder, "Project");
    }

    private static void deleteProject(ProjectTreeNode projectNode, String projectName, File projectFolder, boolean deleteFolder, String projectKind) {
        activeWorkspace.projects.remove(projectNode);
        activeWorkspace.projectsOpenByName.remove(projectName);
        activeWorkspace.projectsName.remove(projectName);
        projectNode.childrenRemoved(new ArrayList<ProjectTreeNode>());

        if (deleteFolder) {
            if (projectFolder.exists() && delete(projectFolder)) {
                Notification.addSuccess(projectKind + " " + projectName + " and its folder were successfully deleted.");
            } else if (!projectFolder.exists()) {
                Notification.addWarn(projectKind + " " + projectName + " was removed from the workspace, but its folder was not found on disk.");
            } else {
                Notification.addError("Error while deleting " + projectKind.toLowerCase() + " " + projectName + ". Files may remain in the workspace.");
            }
        } else {
            Notification.addSuccess(projectKind + " " + projectName + " was removed from the workspace.");
        }
        saveActive();
    }

    private static boolean delete(File f) {
        if (Files.isSymbolicLink(f.toPath())) {
            return f.delete();
        } else if (f.isDirectory()) {
            boolean b = true;
            for (File c : Objects.requireNonNull(f.listFiles()))
                b &= delete(c);
            return b & f.delete();
        } else {
            return f.delete();
        }
    }

    @Override
    public GameDataSet getDataSet() {
        return null;
    }

    @Override
    public Type getDataType() {
        return null;
    }

    @Override
    public boolean isEmpty() {
        return projects.isEmpty();
    }


    @Override
    public boolean needsSaving() {
        for (ProjectTreeNode node : projects) {
            if (node.needsSaving()) return true;
        }
        return false;
    }
}
