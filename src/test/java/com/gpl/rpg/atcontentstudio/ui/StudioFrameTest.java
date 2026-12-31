package com.gpl.rpg.atcontentstudio.ui;

import com.gpl.rpg.atcontentstudio.model.Workspace;
import com.gpl.rpg.atcontentstudio.utils.FileUtils;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

public class StudioFrameTest {
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void preservesSavedSizeDuringStartupAndTracksLaterResizes() throws Exception {
        assumeTrue(!GraphicsEnvironment.isHeadless());
        Workspace previousWorkspace = Workspace.activeWorkspace;
        Workspace workspace = new Workspace(temporaryFolder.newFolder("workspace"));
        Workspace.activeWorkspace = workspace;
        Dimension savedSize = new Dimension(900, 650);
        workspace.preferences.windowSize = new Dimension(savedSize);
        StudioFrame[] frame = new StudioFrame[1];
        CountDownLatch opened = new CountDownLatch(1);
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new StudioFrame("test");
                assertEquals(savedSize, frame[0].getSize());
                frame[0].setSize(300, 200);
                notifyResizeListeners(frame[0]);
                assertEquals(savedSize, workspace.preferences.windowSize);
                frame[0].setSize(savedSize);
                frame[0].addWindowListener(new WindowAdapter() {
                    @Override
                    public void windowOpened(WindowEvent e) {
                        opened.countDown();
                    }
                });
                frame[0].setVisible(true);
            });
            assertTrue("Window did not open", opened.await(10, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(savedSize, frame[0].getSize());
                assertEquals(savedSize, workspace.preferences.windowSize);
                JSplitPane topDown = (JSplitPane) frame[0].getContentPane().getComponent(0);
                JSplitPane leftRight = (JSplitPane) topDown.getTopComponent();
                assertEquals(600, topDown.getDividerLocation());
                assertEquals(200, leftRight.getDividerLocation());
                Dimension resized = new Dimension(850, 600);
                frame[0].setSize(resized);
                notifyResizeListeners(frame[0]);
                assertEquals(resized, workspace.preferences.windowSize);
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (frame[0] != null) {
                    frame[0].dispose();
                }
                Workspace.activeWorkspace = previousWorkspace;
            });
        }
    }

    @Test
    public void usesFallbackSizeAndProportionalDividersAfterLayout() throws Exception {
        assumeTrue(!GraphicsEnvironment.isHeadless());
        Workspace previousWorkspace = Workspace.activeWorkspace;
        Workspace workspace = new Workspace(temporaryFolder.newFolder("workspace"));
        Workspace.activeWorkspace = workspace;
        workspace.preferences.windowSize = null;
        workspace.preferences.splittersPositions.clear();
        StudioFrame[] frame = new StudioFrame[1];
        CountDownLatch opened = new CountDownLatch(1);
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new StudioFrame("test");
                frame[0].addWindowListener(new WindowAdapter() {
                    @Override
                    public void windowOpened(WindowEvent e) {
                        opened.countDown();
                    }
                });
                frame[0].setVisible(true);
            });
            assertTrue("Window did not open", opened.await(10, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(new Dimension(800, 600), frame[0].getSize());
                JSplitPane topDown = (JSplitPane) frame[0].getContentPane().getComponent(0);
                JSplitPane leftRight = (JSplitPane) topDown.getTopComponent();
                assertEquals((int) ((topDown.getHeight() - topDown.getDividerSize()) * 0.8),
                        topDown.getDividerLocation());
                assertEquals((int) ((leftRight.getWidth() - leftRight.getDividerSize()) * 0.3),
                        leftRight.getDividerLocation());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (frame[0] != null) {
                    frame[0].dispose();
                }
                Workspace.activeWorkspace = previousWorkspace;
            });
        }
    }

    @Test
    public void ignoresOpeningGeometryEventsAndTracksSubsequentRealEvents() throws Exception {
        assumeTrue(!GraphicsEnvironment.isHeadless());
        Workspace previousWorkspace = Workspace.activeWorkspace;
        Dimension savedSize = new Dimension(900, 650);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getDefaultScreenDevice().getDefaultConfiguration().getBounds();
        Point savedLocation = new Point(screen.x + 50, screen.y + 50);
        Workspace initialWorkspace = new Workspace(temporaryFolder.newFolder("workspace"));
        initialWorkspace.preferences.windowSize = new Dimension(savedSize);
        initialWorkspace.preferences.windowLocation = new Point(savedLocation);
        initialWorkspace.save();
        Workspace.setActive(initialWorkspace.baseFolder);
        Workspace workspace = Workspace.activeWorkspace;
        StudioFrame[] frame = new StudioFrame[1];
        CountDownLatch opened = new CountDownLatch(1);
        AtomicReference<Dimension> sizeAtOpen = new AtomicReference<>();
        AtomicReference<Point> locationAtOpen = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new StudioFrame("test");
                assertEquals(savedSize, frame[0].getSize());
                assertEquals(savedLocation, frame[0].getLocation());
                frame[0].addWindowListener(new WindowAdapter() {
                    @Override
                    public void windowOpened(WindowEvent e) {
                        frame[0].setSize(300, 200);
                        frame[0].setLocation(screen.x + 100, screen.y + 100);
                        notifyResizeListeners(frame[0]);
                        notifyMoveListeners(frame[0]);
                        sizeAtOpen.set(new Dimension(workspace.preferences.windowSize));
                        locationAtOpen.set(new Point(workspace.preferences.windowLocation));
                        frame[0].setSize(savedSize);
                        frame[0].setLocation(savedLocation);
                        opened.countDown();
                    }
                });
                frame[0].setVisible(true);
            });
            assertTrue("Window did not open", opened.await(10, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(savedSize, sizeAtOpen.get());
                assertEquals(savedLocation, locationAtOpen.get());
                assertEquals(savedSize, frame[0].getSize());
                assertEquals(savedLocation, frame[0].getLocation());
            });
            Map<?, ?> diskPreferences = (Map<?, ?>) FileUtils.mapFromJsonFile(workspace.settingsFile).get("preferences");
            Map<?, ?> diskSize = (Map<?, ?>) diskPreferences.get("windowSize");
            assertEquals(savedSize.width, ((Number) diskSize.get("width")).intValue());
            assertEquals(savedSize.height, ((Number) diskSize.get("height")).intValue());

            Dimension resized = new Dimension(850, 600);
            Point moved = new Point(screen.x + 120, screen.y + 120);
            CountDownLatch resizedEvent = new CountDownLatch(1);
            CountDownLatch movedEvent = new CountDownLatch(1);
            SwingUtilities.invokeAndWait(() -> {
                frame[0].addComponentListener(new ComponentAdapter() {
                    @Override
                    public void componentResized(ComponentEvent e) {
                        if (resized.equals(frame[0].getSize())) {
                            resizedEvent.countDown();
                        }
                    }

                    @Override
                    public void componentMoved(ComponentEvent e) {
                        if (moved.equals(frame[0].getLocation())) {
                            movedEvent.countDown();
                        }
                    }
                });
                frame[0].setSize(resized);
                frame[0].setLocation(moved);
            });
            assertTrue("Resize event was not delivered", resizedEvent.await(10, TimeUnit.SECONDS));
            assertTrue("Move event was not delivered", movedEvent.await(10, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(resized, workspace.preferences.windowSize);
                assertEquals(moved, workspace.preferences.windowLocation);
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (frame[0] != null) {
                    frame[0].dispose();
                }
                Workspace.activeWorkspace = previousWorkspace;
            });
        }
    }

    @Test
    public void centersWindowWhenSavedLocationIsOffScreen() throws Exception {
        assumeTrue(!GraphicsEnvironment.isHeadless());
        Workspace previousWorkspace = Workspace.activeWorkspace;
        Workspace workspace = new Workspace(temporaryFolder.newFolder("workspace"));
        Workspace.activeWorkspace = workspace;
        Point savedLocation = new Point(Integer.MAX_VALUE / 2, Integer.MAX_VALUE / 2);
        workspace.preferences.windowLocation = savedLocation;
        StudioFrame[] frame = new StudioFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new StudioFrame("test");
                Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment()
                        .getDefaultScreenDevice().getDefaultConfiguration().getBounds();
                assertTrue(screen.intersects(frame[0].getBounds()));
                assertEquals(savedLocation, workspace.preferences.windowLocation);
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (frame[0] != null) {
                    frame[0].dispose();
                }
                Workspace.activeWorkspace = previousWorkspace;
            });
        }
    }

    private static void notifyResizeListeners(StudioFrame frame) {
        ComponentEvent event = new ComponentEvent(frame, ComponentEvent.COMPONENT_RESIZED);
        for (ComponentListener listener : frame.getComponentListeners()) {
            listener.componentResized(event);
        }
    }

    private static void notifyMoveListeners(StudioFrame frame) {
        ComponentEvent event = new ComponentEvent(frame, ComponentEvent.COMPONENT_MOVED);
        for (ComponentListener listener : frame.getComponentListeners()) {
            listener.componentMoved(event);
        }
    }
}
