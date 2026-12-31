package com.gpl.rpg.atcontentstudio;

import com.gpl.rpg.atcontentstudio.model.Project;
import com.gpl.rpg.atcontentstudio.model.Workspace;
import com.gpl.rpg.atcontentstudio.ui.StudioFrame;
import com.gpl.rpg.atcontentstudio.ui.WorkerDialog;
import com.gpl.rpg.atcontentstudio.ui.WorkspaceSelector;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import prefuse.data.expression.parser.ExpressionParser;

import javax.swing.*;
import javax.swing.event.HyperlinkEvent;
import javax.swing.event.HyperlinkListener;
import javax.swing.plaf.FontUIResource;
import java.lang.management.ManagementFactory;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.http.HttpTimeoutException;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ATContentStudio {

    private static final String WORKSPACE_ARGUMENT = "--workspace";
    private static final String SHORT_WORKSPACE_ARGUMENT = "-w";
    private static final String PROJECT_ARGUMENT = "--project";
    private static final String SHORT_PROJECT_ARGUMENT = "-p";
    private static final String EXPORT_TARGET_ARGUMENT = "--export-target";
    private static final String SHORT_EXPORT_TARGET_ARGUMENT = "-t";
    private static final String SHORT_QUIET_ARGUMENT = "-q";
    private static final String QUIET_ARGUMENT = "--quiet";
    private static final String SKIP_LOCK_CHECK_ARGUMENT = "--skip-lock-check";
    private static final String IGNORE_EXISTING_CONFIG_ARGUMENT = "--ignore-config";
    private static final String SHOW_CONSOLE_ARGUMENT = "--show-console";
    private static final String REGENERATE_WORLD_FILES_ARGUMENT = "--regenerate-world-files";
    private static final String RESTART_HELPER_ARGUMENT = "--restart-helper";
    private static final String WAIT_FOR_PID_ARGUMENT = "--wait-for-pid";
    private static final String HELP_ARGUMENT = "--help";
    private static final String SHORT_HELP_ARGUMENT = "-h";
    private static final String IGNORE_EXISTING_CONFIG_PROPERTY = "atcs.ignoreConfig";
    private static final long RESTART_PARENT_WAIT_TIMEOUT_MILLIS = 30_000L;
    private static final long RESTART_LOCK_WAIT_TIMEOUT_MILLIS = 10_000L;
    private static final long RESTART_WAIT_SLEEP_MILLIS = 100L;

    public static final String APP_NAME = "Andor's Trail Content Studio";
    public static final String APP_VERSION = readVersionFromFile();

    public static final String CHECK_UPDATE_URL = "https://andorstrail.com/static/ATCS_latest";
    public static final String DOWNLOAD_URL = "https://andorstrail.com/viewtopic.php?f=6&t=4806";

    public static final String FONT_SCALE_ENV_VAR_NAME = "FONT_SCALE";

    public static boolean STARTED = false;
    public static float SCALING = 1.0f;
    public static StudioFrame frame = null;

    // Need to keep a strong reference to it, to avoid garbage collection that'll
    // reset these loggers.
    public static final List<Logger> configuredLoggers = new LinkedList<Logger>();
    private static String startupExportTarget;
    private static boolean quietMode;
    private static boolean headlessExportMode;
    private static boolean skipLockCheck;

    /**
     * @param args
     */
    public static void main(String[] args) {
        StartupArguments startupArguments = new StartupArguments();
        CommandLine commandLine = new CommandLine(startupArguments);
        try {
            commandLine.parseArgs(args);
        } catch (CommandLine.ParameterException e) {
            System.err.println("Argument error: " + e.getMessage());
            printCommandLineUsage(System.err);
            System.exit(2);
            return;
        }

        if (startupArguments.ignoreExistingConfig) {
            System.setProperty(IGNORE_EXISTING_CONFIG_PROPERTY, "true");
        }

        startupExportTarget = startupArguments.getDefaultExportTarget();
        quietMode = startupArguments.quiet;
        headlessExportMode = startupArguments.isHeadlessExportRequested();
        skipLockCheck = startupArguments.skipLockCheck;

        if (startupArguments.help) {
            printCommandLineUsage(System.out);
            System.exit(0);
            return;
        }

        if (startupArguments.showConsole) {
            if (isWindows()) {
                if (!enableWindowsConsole()) {
                    System.err.println("Failed to allocate a console window.");
                }
            } else {
                System.err.println("--show-console is only supported on Windows.");
            }
        }

        if (startupArguments.isHeadlessExportRequested()) {
            System.setProperty("java.awt.headless", "true");
            int exitCode = runHeadlessProjectTask(startupArguments);
            System.exit(exitCode);
            return;
        }

        String fontScaling = System.getProperty(FONT_SCALE_ENV_VAR_NAME);
        Float fontScale;
        if (fontScaling != null) {
            try {
                fontScale = Float.parseFloat(fontScaling);
                SCALING = fontScale;
            } catch (NumberFormatException e) {
                System.err.println("Failed to parse font scaling parameter. Using default.");
                e.printStackTrace();
            }
        }

        ConfigCache.init();

        if (startupArguments.restartHelper) {
            if (!waitForRestartParentAndLock(startupArguments.workspaceRoot, startupArguments.waitForPid)) {
                System.exit(1);
                return;
            }
        }

        String laf = ConfigCache.getFavoriteLaFClassName();
        boolean requestedLookAndFeelApplied = setLookAndFeel(laf);
        if (!requestedLookAndFeelApplied && !isBlank(laf)) {
            ConfigCache.setFavoriteLaFClassName(UIManager.getLookAndFeel().getClass().getName());
        }

        // Need to keep a strong reference to it, to avoid garbage collection that'll
        // reset this setting.
        Logger l = Logger.getLogger(ExpressionParser.class.getName());
        l.setLevel(Level.OFF);
        configuredLoggers.add(l);

        File startupWorkspace = startupArguments.workspaceRoot != null
                ? startupArguments.workspaceRoot
                : getStartupWorkspace();
        if (startupWorkspace != null) {
            loadWorkspaceInCurrentProcess(startupWorkspace);
        } else {
            showWorkspaceSelector();
        }
    }

    public static String getDefaultExportTarget() {
        if (!isBlank(startupExportTarget)) {
            return startupExportTarget;
        }
        return null;
    }

    public static boolean hasDefaultExportTarget() {
        return !isBlank(getDefaultExportTarget());
    }

    private static int runHeadlessProjectTask(StartupArguments startupArguments) {
        if (startupArguments.workspaceRoot == null) {
            return failCommandLineExport("The --workspace argument is required when using headless project commands.", null, true);
        }
        if (isBlank(startupArguments.projectName)) {
            return failCommandLineExport("The --project argument must not be empty.", null, true);
        }
        if (!startupArguments.exportRequested() && !startupArguments.regenerateWorldFiles) {
            return failCommandLineExport("Specify --export-target and/or --regenerate-world-files.", null, true);
        }

        File workspaceRoot = startupArguments.workspaceRoot.getAbsoluteFile();
        if (!Workspace.isValidWorkspaceRoot(workspaceRoot)) {
            return failCommandLineExport(
                    "The selected workspace is not valid: " + workspaceRoot.getAbsolutePath(),
                    null,
                    false
            );
        }

        ConfigCache.init();

        if (!skipLockCheck) {
            WorkspaceInstanceLock.AcquireResult lockResult = WorkspaceInstanceLock.acquireForCurrentProcess(workspaceRoot);
            if (lockResult.isLockedByAnotherProcess()) {
                return failCommandLineExport(
                        "This workspace is already open in another ATCS instance: " + workspaceRoot.getAbsolutePath(),
                        null,
                        false
                );
            }
            if (!lockResult.isAcquired()) {
                return failCommandLineExport(
                        "Unable to lock workspace: " + workspaceRoot.getAbsolutePath() + (isBlank(lockResult.getErrorMessage()) ? "" : "\n" + lockResult.getErrorMessage()),
                        null,
                        false
                );
            }
        }

        try {
            rememberWorkspace(workspaceRoot);
            logInfo("Loading workspace: " + workspaceRoot.getAbsolutePath());
            if (skipLockCheck) {
                logInfo("Skipping workspace lock check.");
            }
            Workspace.setActive(workspaceRoot);

            logInfo("Loading project: " + startupArguments.projectName);
            Project project = Workspace.activeWorkspace.loadProjectByName(startupArguments.projectName);
            if (project == null) {
                return failCommandLineExport(
                        "Project not found in workspace: " + startupArguments.projectName + "\nAvailable projects: " + String.join(", ", getSortedProjectNames()),
                        null,
                        false
                );
            }

            logInfo("Project loaded: " + project.name);
            if (startupArguments.regenerateWorldFiles) {
                logInfo("Regenerating world files for project '" + project.name + "'");
                project.regenerateWorldFiles();
            }
            if (startupArguments.exportRequested()) {
                File exportTarget = new File(startupArguments.exportTarget).getAbsoluteFile();
                validateHeadlessExportTarget(exportTarget);
                logInfo("Exporting project '" + project.name + "' to " + exportTarget.getAbsolutePath());

                if (isZipExportTarget(exportTarget)) {
                    project.exportProjectAsZipPackageSync(exportTarget);
                } else {
                    project.exportProjectOverGameSourceSync(exportTarget);
                }
            }

            logInfo("Headless project command completed successfully.");
            return 0;
        } catch (Exception e) {
            return failCommandLineExport("Headless project command failed.", e, false);
        } finally {
            if (!skipLockCheck) {
                WorkspaceInstanceLock.releaseCurrentWorkspace();
            }
        }
    }

    private static List<String> getSortedProjectNames() {
        if (Workspace.activeWorkspace == null || Workspace.activeWorkspace.projectsName == null || Workspace.activeWorkspace.projectsName.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> projectNames = new ArrayList<>(Workspace.activeWorkspace.projectsName);
        Collections.sort(projectNames);
        return projectNames;
    }

    private static void validateHeadlessExportTarget(File exportTarget) {
        if (exportTarget == null) {
            throw new IllegalArgumentException("Export target is missing.");
        }

        if (isZipExportTarget(exportTarget)) {
            File parentFolder = exportTarget.getParentFile();
            if (parentFolder != null && !parentFolder.isDirectory()) {
                throw new IllegalArgumentException("Zip export target folder does not exist: " + parentFolder.getAbsolutePath());
            }
            return;
        }

        if (!exportTarget.exists() || !exportTarget.isDirectory()) {
            throw new IllegalArgumentException("Game-source export target must be an existing directory: " + exportTarget.getAbsolutePath());
        }
    }

    private static boolean isZipExportTarget(File exportTarget) {
        return exportTarget.getName().toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    private static int failCommandLineExport(String message, Throwable error, boolean showUsage) {
        System.err.println(message);
        if (error != null) {
            error.printStackTrace(System.err);
        }
        if (showUsage) {
            printCommandLineUsage(System.err);
        }
        return 1;
    }

    private static void logInfo(String message) {
        if (!quietMode) {
            System.out.println(message);
        }
    }

    public static boolean isHeadlessExportMode() {
        return headlessExportMode;
    }

    public static boolean isSkipLockCheckEnabled() {
        return skipLockCheck;
    }

    public static void logHeadlessDetail(String message) {
        if (headlessExportMode) {
            logInfo(message);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static void printCommandLineUsage(PrintStream stream) {
        new CommandLine(new StartupArguments()).usage(stream);
    }

    private static File getStartupWorkspace() {
        File latestWorkspace = ConfigCache.getLatestWorkspace();
        if (Workspace.isValidWorkspaceRoot(latestWorkspace)) {
            return latestWorkspace.getAbsoluteFile();
        }

        return null;
    }

    private static void showWorkspaceSelector() {
        final WorkspaceSelector wsSelect = new WorkspaceSelector();
        wsSelect.pack();
        wsSelect.setLocationRelativeTo(null);
        wsSelect.addWindowListener(new WindowAdapter() {
            @Override
            public synchronized void windowClosed(WindowEvent e) {
                if (wsSelect.selected != null && !STARTED) {
                    loadWorkspaceInCurrentProcess(new File(wsSelect.selected));
                }
            }
        });
        wsSelect.setVisible(true);
    }

    private static void loadWorkspaceInCurrentProcess(File workspaceRoot) {
        if (workspaceRoot == null) {
            return;
        }

        final File normalizedWorkspaceRoot = workspaceRoot.getAbsoluteFile();
        File workspaceSettingsFile = new File(normalizedWorkspaceRoot, Workspace.WS_SETTINGS_FILE_JSON);
        if (workspaceSettingsFile.exists() && !Workspace.isValidWorkspaceRoot(normalizedWorkspaceRoot)) {
            JOptionPane.showMessageDialog(
                    frame,
                    "The workspace settings file is empty, unreadable, malformed, or incompatible:\n"
                            + workspaceSettingsFile.getAbsolutePath(),
                    "Unable to Load Workspace",
                    JOptionPane.ERROR_MESSAGE
            );
            if (!STARTED) {
                showWorkspaceSelector();
            }
            return;
        }

        if (!skipLockCheck) {
            WorkspaceInstanceLock.AcquireResult lockResult = WorkspaceInstanceLock.acquireForCurrentProcess(normalizedWorkspaceRoot);
            if (lockResult.isLockedByAnotherProcess()) {
                showWorkspaceAlreadyOpenMessage(normalizedWorkspaceRoot);
                if (!STARTED) {
                    showWorkspaceSelector();
                }
                return;
            }
            if (!lockResult.isAcquired()) {
                showWorkspaceLockError(normalizedWorkspaceRoot, lockResult.getErrorMessage());
                if (!STARTED) {
                    showWorkspaceSelector();
                }
                return;
            }
        }

        rememberWorkspace(normalizedWorkspaceRoot);
        STARTED = true;
        WorkerDialog.showTaskMessage("Loading workspace...", null, () -> {
            Workspace.setActive(normalizedWorkspaceRoot);
            if (Workspace.activeWorkspace.settings.useInternet.getCurrentValue()
                    && Workspace.activeWorkspace.settings.checkUpdates.getCurrentValue()) {
                new Thread(ATContentStudio::checkUpdate).start();
            }

            SwingUtilities.invokeLater(() -> {
                frame = new StudioFrame(buildFrameTitle(normalizedWorkspaceRoot));
                frame.setDefaultCloseOperation(StudioFrame.DO_NOTHING_ON_CLOSE);
                frame.setVisible(true);
                SwingUtilities.invokeLater(() -> frame.restoreWorkspaceUiState());
            });
        });
    }

    public static String buildFrameTitle(File workspaceRoot) {
        return APP_NAME + " " + APP_VERSION + " [" + getWorkspaceDisplayPath(workspaceRoot) + "]";
    }

    public static String getWorkspaceDisplayPath(File workspaceRoot) {
        if (workspaceRoot == null) {
            return "";
        }

        File normalizedWorkspaceRoot = workspaceRoot.getAbsoluteFile();
        String home = System.getProperty("user.home");
        if (home != null && !home.isEmpty()) {
            try {
                Path homePath = new File(home).getAbsoluteFile().toPath().normalize();
                Path workspacePath = normalizedWorkspaceRoot.toPath().normalize();
                if (workspacePath.startsWith(homePath)) {
                    Path relativePath = homePath.relativize(workspacePath);
                    if (relativePath.getNameCount() == 0) {
                        return "~";
                    }
                    return "~" + File.separator + relativePath;
                }
            } catch (RuntimeException ignored) {
            }
        }

        return normalizedWorkspaceRoot.getAbsolutePath();
    }

    public static void launchWorkspaceProcess(File workspaceRoot) throws IOException {
        if (workspaceRoot == null) {
            throw new IllegalArgumentException("workspaceRoot must not be null");
        }

        File normalizedWorkspaceRoot = workspaceRoot.getAbsoluteFile();
        if (!skipLockCheck) {
            if (WorkspaceInstanceLock.isLockedByAnotherProcess(normalizedWorkspaceRoot)) {
                showWorkspaceAlreadyOpenMessage(normalizedWorkspaceRoot);
                return;
            }
        }
        rememberWorkspace(normalizedWorkspaceRoot);

        List<String> command = new ArrayList<>();
        command.add(new File(new File(System.getProperty("java.home"), "bin"), "java").getAbsolutePath());
        command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(ATContentStudio.class.getName());
        command.add(WORKSPACE_ARGUMENT);
        command.add(normalizedWorkspaceRoot.getAbsolutePath());
        if (!isBlank(startupExportTarget)) {
            command.add(EXPORT_TARGET_ARGUMENT);
            command.add(startupExportTarget);
        }
        if (skipLockCheck) {
            command.add(SKIP_LOCK_CHECK_ARGUMENT);
        }
        new ProcessBuilder(command).start();
    }

    public static void restartWorkspaceProcess(File workspaceRoot) throws IOException {
        if (workspaceRoot == null) {
            throw new IllegalArgumentException("workspaceRoot must not be null");
        }

        File normalizedWorkspaceRoot = workspaceRoot.getAbsoluteFile();
        rememberWorkspace(normalizedWorkspaceRoot);

        List<String> command = new ArrayList<>();
        command.add(new File(new File(System.getProperty("java.home"), "bin"), "java").getAbsolutePath());
        command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(ATContentStudio.class.getName());
        command.add(RESTART_HELPER_ARGUMENT);
        command.add(WAIT_FOR_PID_ARGUMENT);
        command.add(Long.toString(ProcessHandle.current().pid()));
        command.add(WORKSPACE_ARGUMENT);
        command.add(normalizedWorkspaceRoot.getAbsolutePath());
        if (!isBlank(startupExportTarget)) {
            command.add(EXPORT_TARGET_ARGUMENT);
            command.add(startupExportTarget);
        }
        if (skipLockCheck) {
            command.add(SKIP_LOCK_CHECK_ARGUMENT);
        }
        new ProcessBuilder(command).start();
    }

    public static void shutdownCurrentProcess(int statusCode) {
        WorkspaceInstanceLock.releaseCurrentWorkspace();
        System.exit(statusCode);
    }

    private static boolean waitForRestartParentAndLock(File workspaceRoot, Long waitForPid) {
        if (waitForPid != null && waitForPid.longValue() > 0L) {
            if (!waitForProcessExit(waitForPid.longValue(), RESTART_PARENT_WAIT_TIMEOUT_MILLIS)) {
                String message = "Timed out while waiting for the previous ATCS process to exit.";
                Notification.addError(message);
                System.err.println(message + " PID: " + waitForPid.longValue());
                return false;
            }
        }

        if (workspaceRoot == null || skipLockCheck) {
            return true;
        }

        long deadline = System.currentTimeMillis() + RESTART_LOCK_WAIT_TIMEOUT_MILLIS;
        while (WorkspaceInstanceLock.isLockedByAnotherProcess(workspaceRoot)) {
            if (System.currentTimeMillis() >= deadline) {
                String message = "Timed out while waiting for the workspace lock to be released.";
                Notification.addError(message);
                System.err.println(message + " Workspace: " + workspaceRoot.getAbsolutePath());
                return false;
            }
            sleepQuietly(RESTART_WAIT_SLEEP_MILLIS);
        }

        return true;
    }

    private static boolean waitForProcessExit(long pid, long timeoutMillis) {
        Optional<ProcessHandle> processHandle = ProcessHandle.of(pid);
        if (processHandle.isEmpty()) {
            return true;
        }

        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (processHandle.get().isAlive()) {
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            sleepQuietly(RESTART_WAIT_SLEEP_MILLIS);
        }

        return true;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void showWorkspaceAlreadyOpenMessage(File workspaceRoot) {
        String message = "This workspace is already open in another ATCS instance.\n\nPath: " + workspaceRoot.getAbsolutePath();
        Notification.addWarn(message);
        JOptionPane.showMessageDialog(frame, message, "Workspace already open", JOptionPane.WARNING_MESSAGE);
    }

    private static void showWorkspaceLockError(File workspaceRoot, String errorMessage) {
        String message = "Unable to lock workspace:\n" + workspaceRoot.getAbsolutePath();
        if (errorMessage != null && !errorMessage.isEmpty()) {
            message += "\n\n" + errorMessage;
        }
        Notification.addError(message);
        JOptionPane.showMessageDialog(frame, message, "Workspace lock error", JOptionPane.ERROR_MESSAGE);
    }

    private static void rememberWorkspace(File workspaceRoot) {
        for (File knownWorkspace : ConfigCache.getKnownWorkspaces()) {
            if (workspaceRoot.equals(knownWorkspace)) {
                if (!workspaceRoot.equals(ConfigCache.getLatestWorkspace())) {
                    ConfigCache.setLatestWorkspace(knownWorkspace);
                }
                return;
            }
        }

        ConfigCache.addWorkspace(workspaceRoot);
        ConfigCache.setLatestWorkspace(workspaceRoot);
    }

    private static boolean enableWindowsConsole() {
        if (WindowsConsole.KERNEL32.AttachConsole(WindowsConsole.ATTACH_PARENT_PROCESS) || WindowsConsole.KERNEL32.AllocConsole()) {
            redirectStandardStreamsToConsole();
            return true;
        }
        return false;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static void redirectStandardStreamsToConsole() {
        try {
            PrintStream consoleOut = new PrintStream(new FileOutputStream("CONOUT$"), true);
            System.setOut(consoleOut);
            System.setErr(consoleOut);
            System.setIn(new FileInputStream("CONIN$"));
        } catch (IOException e) {
            throw new IllegalStateException("Console was allocated but standard streams could not be redirected.", e);
        }
    }

    private static final class WindowsConsole {
        private static final int ATTACH_PARENT_PROCESS = -1;
        private static final Kernel32 KERNEL32 = com.sun.jna.Native.load("kernel32", Kernel32.class);

        private WindowsConsole() {
        }

        private interface Kernel32 extends com.sun.jna.Library {
            boolean AttachConsole(int dwProcessId);
            boolean AllocConsole();
        }
    }

    @Command(
            name = "ATContentStudio",
            sortOptions = false,
            customSynopsis = {
                    "  GUI mode:",
                    "    ATContentStudio [--help] [--show-console] [--workspace <workspace>] [--export-target <path>] [--skip-lock-check] [--ignore-config]",
                    "  Headless project mode:",
                    "    ATContentStudio [--help] [--show-console] --workspace <workspace> --project <project-name> (--export-target <target> | --regenerate-world-files) [-q|--quiet] [--skip-lock-check] [--ignore-config]"
            },
            description = "Launches Andor's Trail Content Studio in GUI mode or headless project mode.",
            footer = {
                    "Notes:",
                    "  - If <target> ends with .zip, ATCS exports a zip package.",
                    "  - Otherwise, <target> must be an existing game-source directory.",
                    "  - --regenerate-world-files rewrites all .world files for created and altered worldmap segments.",
                    "  - --show-console allocates and attaches a console window (Windows platform only).",
                    "  - --skip-lock-check bypasses single-instance workspace locking.",
                    "  - --ignore-config ignores saved global config and behaves like a fresh install for this run.",
            }
    )
    private static final class StartupArguments {
        @Option(names = {SHORT_WORKSPACE_ARGUMENT, WORKSPACE_ARGUMENT}, paramLabel = "<workspace>", description = "Workspace root to open.")
        private File workspaceRoot;

        @Option(names = {SHORT_PROJECT_ARGUMENT, PROJECT_ARGUMENT}, paramLabel = "<project-name>", description = "Project to export in headless mode.")
        private String projectName;

        @Option(names = {SHORT_EXPORT_TARGET_ARGUMENT, EXPORT_TARGET_ARGUMENT}, paramLabel = "<target>", description = "Zip file or existing game-source directory to export to.")
        private String exportTarget;

        @Option(names = REGENERATE_WORLD_FILES_ARGUMENT, description = "Regenerates all .world files for created and altered worldmap segments.")
        private boolean regenerateWorldFiles;

        @Option(names = {SHORT_QUIET_ARGUMENT, QUIET_ARGUMENT}, description = "Suppresses informational console output in headless mode.")
        private boolean quiet;

        @Option(names = SKIP_LOCK_CHECK_ARGUMENT, description = "Bypasses single-instance workspace locking.")
        private boolean skipLockCheck;

        @Option(names = IGNORE_EXISTING_CONFIG_ARGUMENT, description = "Ignores saved global config and behaves like a fresh install for this run.")
        private boolean ignoreExistingConfig;

        @Option(names = SHOW_CONSOLE_ARGUMENT, description = "Allocates and attaches a Windows console window.")
        private boolean showConsole;

        @Option(names = RESTART_HELPER_ARGUMENT, hidden = true)
        private boolean restartHelper;

        @Option(names = WAIT_FOR_PID_ARGUMENT, hidden = true)
        private Long waitForPid;

        @Option(names = {SHORT_HELP_ARGUMENT, HELP_ARGUMENT}, usageHelp = true, description = "Prints this message and exits.")
        private boolean help;

        private boolean isHeadlessExportRequested() {
            return !isBlank(projectName) && (exportRequested() || regenerateWorldFiles);
        }

        private String getDefaultExportTarget() {
            return exportTarget;
        }

        private boolean exportRequested() {
            return !isBlank(exportTarget);
        }
    }

    public static boolean setLookAndFeel(String laf) {
        boolean requestedApplied = true;
        if (laf == null)
        {
            System.out.println("No look and feel specified, using system default.");
            laf = UIManager.getSystemLookAndFeelClassName();
        }

        try {
            UIManager.setLookAndFeel(laf);
        } catch (ClassNotFoundException | InstantiationException | UnsupportedLookAndFeelException | IllegalAccessException e) {
            requestedApplied = false;
            String fallback = UIManager.getSystemLookAndFeelClassName();
            if (!Objects.equals(laf, fallback)) {
                try {
                    UIManager.setLookAndFeel(fallback);
                    System.err.println("Look and feel '" + laf + "' is unavailable. Falling back to system default: " + fallback);
                } catch (ClassNotFoundException | InstantiationException | UnsupportedLookAndFeelException | IllegalAccessException fallbackError) {
                    String crossPlatform = UIManager.getCrossPlatformLookAndFeelClassName();
                    if (!Objects.equals(laf, crossPlatform) && !Objects.equals(fallback, crossPlatform)) {
                        try {
                            UIManager.setLookAndFeel(crossPlatform);
                            System.err.println("Look and feel '" + laf + "' is unavailable. Falling back to cross-platform default: " + crossPlatform);
                        } catch (ClassNotFoundException | InstantiationException | UnsupportedLookAndFeelException | IllegalAccessException crossPlatformError) {
                            System.err.println("Failed to load a usable look and feel.");
                            System.err.println("Installed look and feel classes: ");
                            for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                                System.err.println("  " + info.getName() + " (" + info.getClassName() + ")");
                            }
                            crossPlatformError.printStackTrace();
                        }
                    }
                }
            }
        }
        var newLaF = UIManager.getLookAndFeel();
        System.out.println("Using look and feel: " + newLaF.getName() + " (" + newLaF.getClass().getName() + ")");

        scaleUIFont();
        return requestedApplied;
    }

    private static void checkUpdate() {
        BufferedReader in = null;
        try {
            URL url = new URL(CHECK_UPDATE_URL);
            in = new BufferedReader(new InputStreamReader(url.openStream()));

            String inputLine, lastLine = null;
            while ((inputLine = in.readLine()) != null) {
                lastLine = inputLine;
            }
            if (lastLine != null && APP_VERSION.compareTo(lastLine) < 0) {

                // for copying style
                JLabel label = new JLabel();
                Font font = label.getFont();
                Color color = label.getBackground();

                // create some css from the label's font
                StringBuffer style = new StringBuffer("font-family:" + font.getFamily() + ";");
                style.append("font-weight:" + (font.isBold() ? "bold" : "normal") + ";");
                style.append("font-size:" + font.getSize() + "pt;");
                style.append("background-color: rgb(" + color.getRed() + "," + color.getGreen() + "," + color.getBlue()
                        + ");");

                JEditorPane ep = new JEditorPane("text/html",
                        "<html><body style=\"" + style + "\">" + "You are not running the latest ATCS version.<br/>"
                                + "You can get the latest version (" + lastLine + ") by clicking the link below.<br/>"
                                + "<a href=\"" + DOWNLOAD_URL + "\">" + DOWNLOAD_URL + "</a><br/>" + "<br/>"
                                + "</body></html>");

                ep.setEditable(false);
                ep.setBorder(null);

                ep.addHyperlinkListener(new HyperlinkListener() {

                    @Override
                    public void hyperlinkUpdate(HyperlinkEvent e) {
                        try {
                            if (e.getEventType().equals(HyperlinkEvent.EventType.ACTIVATED)) {
                                Desktop.getDesktop().browse(e.getURL().toURI());
                            }
                        } catch (IOException e1) {
                            e1.printStackTrace();
                        } catch (URISyntaxException e1) {
                            e1.printStackTrace();
                        }
                    }
                });

                JOptionPane.showMessageDialog(null, ep, "Update available", JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (MalformedURLException e) {
            e.printStackTrace();
        } catch (HttpTimeoutException e) {
            System.out.println("Could not connect to url to check for updates (timeout): " + CHECK_UPDATE_URL);
        } catch (IOException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("Server returned HTTP response code:")) {
                System.out.println("Could not fetch current version from server to check for updates (non-success-status): " + e.getMessage());
            } else {
                System.out.println("Could not check for updates: '" + CHECK_UPDATE_URL + "' - " + e.getMessage());
            }
        } finally {
            try {
                if (in != null)
                    in.close();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    public static void scaleUIFont() {
        if (SCALING != 1.0f) {
            System.out.println("Scaling fonts to " + SCALING);
            UIDefaults defaults = UIManager.getLookAndFeelDefaults();
            Map<Object, Object> newDefaults = new HashMap<Object, Object>();
            for (Enumeration<Object> e = defaults.keys(); e.hasMoreElements(); ) {
                Object key = e.nextElement();
                Object value = defaults.get(key);
                if (value instanceof Font) {
                    Font font = (Font) value;
                    int newSize = (int) (font.getSize() * SCALING);
                    if (value instanceof FontUIResource) {
                        newDefaults.put(key, new FontUIResource(font.getName(), font.getStyle(), newSize));
                    } else {
                        newDefaults.put(key, new Font(font.getName(), font.getStyle(), newSize));
                    }
                }
            }
            for (Object key : newDefaults.keySet()) {
                defaults.put(key, newDefaults.get(key));
            }
        }
    }

    private static String readVersionFromFile() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(ATContentStudio.class.getResourceAsStream("/ATCS_latest"))))) {
            return reader.readLine();
        } catch (IOException e) {
            e.printStackTrace();
            return "unknown";
        }
    }
}
