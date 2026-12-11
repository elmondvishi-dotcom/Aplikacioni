package solver;

import common.Config;
import common.Log;
import common.Message;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.text.BadLocationException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.Image;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Solver Service with a graphical interface (Swing, part of standard Java: nothing to install).
 * Same network logic as the console version (SolverCore); only the UI is different.
 *
 *   java -cp battle.jar solver.SolverGui player=alice
 *
 * Threading rule of Swing: components may only be touched on the Event Dispatch Thread.
 * All SolverListener callbacks come from network/worker threads, so they use invokeLater().
 * Blocking RMI calls run on a separate background thread so the window never freezes.
 */
public final class SolverGui implements SolverListener {

    private static final int MAX_LOG_LINES = 400;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final JFrame frame = new JFrame();
    private final ExecutorService background = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gui-background");
        t.setDaemon(true);
        return t;
    });
    private SolverCore core;
    private String player;

    // header
    private final Ui.StatusPill statusPill = new Ui.StatusPill();
    private final JLabel scoreValue = Ui.label("0", Font.BOLD, 30, Ui.GOLD);
    private final JLabel statsLabel = Ui.label("", Font.PLAIN, 12, Ui.MUTED);
    private int displayedScore;
    private int targetScore;
    private Timer scoreAnimation;
    private int correct;
    private int wrong;
    private int timeouts;

    // result banner
    private final Ui.RoundedPanel banner = new Ui.RoundedPanel(Ui.GREEN, 16);
    private final JLabel bannerTitle = Ui.label("", Font.BOLD, 18, Ui.BG);
    private final JLabel bannerDetail = Ui.label("", Font.PLAIN, 13, Ui.BG);
    private final JPanel bannerWrapper = new JPanel(new BorderLayout());
    private Timer bannerTimer;

    // tasks
    private final JPanel tasksPanel = new JPanel();
    private final Map<Integer, TaskCard> cards = new LinkedHashMap<>(); // Swing thread only
    private final JPanel emptyState = new JPanel(new GridBagLayout());
    private final JLabel tasksTitle = Ui.label("OPEN TASKS", Font.BOLD, 13, Ui.MUTED);
    private final JLabel queueLabel = Ui.label("", Font.PLAIN, 12, Ui.MUTED);

    // sidebar
    private final JPanel leaderboardRows = new JPanel();
    private final JLabel boardSource = Ui.label("not loaded yet", Font.PLAIN, 11, Ui.MUTED);
    private final JTextArea activity = new JTextArea();

    public static void main(String[] args) {
        Log.init("SOLVER-GUI");
        System.setProperty("awt.useSystemAAFontSettings", "on");
        Config cfg = Config.load(args);
        SwingUtilities.invokeLater(() -> new SolverGui().launch(cfg));
    }

    private void launch(Config cfg) {
        String p = SolverCore.cleanPlayerName(cfg.get("player", null));
        while (p == null) {
            String input = JOptionPane.showInputDialog(null,
                    "Enter your player name (letters and digits):", "Task Battle", JOptionPane.QUESTION_MESSAGE);
            if (input == null) System.exit(0); // Cancel
            p = SolverCore.cleanPlayerName(input);
        }
        player = p;
        Log.init("SOLVER:" + player);
        try {
            core = new SolverCore(cfg, player, this);
        } catch (IllegalStateException e) {
            JOptionPane.showMessageDialog(null, e.getMessage(), "Configuration error", JOptionPane.ERROR_MESSAGE);
            System.exit(1);
            return;
        }

        buildWindow();
        Log.setListener(line -> SwingUtilities.invokeLater(() -> appendActivity(line)));
        new Timer(250, e -> tick()).start();
        core.start();

        // Load the leaderboard and our saved score shortly after start-up.
        Timer initial = new Timer(2000, e -> {
            refreshLeaderboard();
            loadMyScore();
        });
        initial.setRepeats(false);
        initial.start();
    }

    // ------------------------------------------------------------------ layout

    private void buildWindow() {
        frame.setTitle("Task Battle - " + player);
        frame.setIconImage(createIcon());
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                core.stop();
                frame.dispose();
                System.exit(0);
            }
        });

        JPanel root = new JPanel(new BorderLayout(16, 16));
        root.setBackground(Ui.BG);
        root.setBorder(new EmptyBorder(16, 16, 16, 16));

        JPanel north = new JPanel();
        north.setOpaque(false);
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.add(buildHeader());
        north.add(buildBanner());
        root.add(north, BorderLayout.NORTH);
        root.add(buildTasksArea(), BorderLayout.CENTER);
        root.add(buildSidebar(), BorderLayout.EAST);

        frame.setContentPane(root);
        frame.setMinimumSize(new Dimension(980, 640));
        frame.setSize(1180, 780);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        updateStats();
    }

    private JPanel buildHeader() {
        Ui.RoundedPanel header = new Ui.RoundedPanel(Ui.SURFACE, 20);
        header.setLayout(new BorderLayout());
        header.setBorder(new EmptyBorder(14, 22, 14, 18));
        header.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel brand = vertical();
        brand.add(Ui.label("TASK BATTLE", Font.BOLD, 26, Ui.ACCENT_LIGHT));
        brand.add(Ui.label("Distributed Task Battle System  •  Solver Service", Font.PLAIN, 12, Ui.MUTED));

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 16, 0));
        right.setOpaque(false);

        JPanel playerBox = vertical();
        playerBox.add(Ui.label("PLAYER", Font.BOLD, 11, Ui.MUTED));
        playerBox.add(Ui.label(player, Font.BOLD, 19, Ui.TEXT));
        playerBox.add(statsLabel);

        Ui.RoundedPanel scoreBox = new Ui.RoundedPanel(Ui.SURFACE_2, 16);
        scoreBox.setLayout(new BoxLayout(scoreBox, BoxLayout.Y_AXIS));
        scoreBox.setBorder(new EmptyBorder(6, 18, 6, 18));
        JLabel scoreTitle = Ui.label("SCORE", Font.BOLD, 11, Ui.MUTED);
        scoreTitle.setAlignmentX(Component.CENTER_ALIGNMENT);
        scoreValue.setAlignmentX(Component.CENTER_ALIGNMENT);
        scoreBox.add(scoreTitle);
        scoreBox.add(scoreValue);

        right.add(playerBox);
        right.add(statusPill);
        right.add(scoreBox);

        header.add(brand, BorderLayout.WEST);
        header.add(right, BorderLayout.EAST);
        header.setMaximumSize(new Dimension(Integer.MAX_VALUE, header.getPreferredSize().height));
        return header;
    }

    private JPanel buildBanner() {
        banner.setLayout(new BorderLayout(0, 2));
        banner.setBorder(new EmptyBorder(12, 20, 12, 20));
        banner.add(bannerTitle, BorderLayout.NORTH);
        banner.add(bannerDetail, BorderLayout.CENTER);
        bannerWrapper.setOpaque(false);
        bannerWrapper.setBorder(new EmptyBorder(12, 0, 0, 0));
        bannerWrapper.add(banner);
        bannerWrapper.setAlignmentX(Component.LEFT_ALIGNMENT);
        bannerWrapper.setVisible(false);
        return bannerWrapper;
    }

    private JPanel buildTasksArea() {
        JPanel area = new JPanel(new BorderLayout(0, 10));
        area.setOpaque(false);

        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        titleRow.setBorder(new EmptyBorder(0, 4, 0, 4));
        titleRow.add(tasksTitle, BorderLayout.WEST);
        titleRow.add(queueLabel, BorderLayout.EAST);

        tasksPanel.setLayout(new BoxLayout(tasksPanel, BoxLayout.Y_AXIS));
        tasksPanel.setOpaque(false);

        // Empty state shown while no task is open.
        Ui.RoundedPanel emptyCard = new Ui.RoundedPanel(Ui.SURFACE, 18);
        emptyCard.setLayout(new BoxLayout(emptyCard, BoxLayout.Y_AXIS));
        emptyCard.setBorder(new EmptyBorder(36, 48, 36, 48));
        JLabel big = Ui.label("Waiting for tasks...", Font.BOLD, 20, Ui.TEXT);
        JLabel small = Ui.label("New tasks from the Task Service will appear here automatically.", Font.PLAIN, 13, Ui.MUTED);
        big.setAlignmentX(Component.CENTER_ALIGNMENT);
        small.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyCard.add(big);
        emptyCard.add(Box.createVerticalStrut(8));
        emptyCard.add(small);
        emptyState.setOpaque(false);
        emptyState.add(emptyCard);
        emptyState.setBorder(new EmptyBorder(60, 0, 0, 0));

        WidthTrackingPanel holder = new WidthTrackingPanel(new BorderLayout());
        holder.setBackground(Ui.BG);
        holder.add(tasksPanel, BorderLayout.NORTH);
        refreshEmptyState();

        JScrollPane scroll = Ui.darkScroll(holder, Ui.BG);
        area.add(titleRow, BorderLayout.NORTH);
        area.add(scroll, BorderLayout.CENTER);
        return area;
    }

    private JPanel buildSidebar() {
        JPanel side = new JPanel(new BorderLayout(0, 16));
        side.setOpaque(false);
        side.setPreferredSize(new Dimension(360, 100));

        // Leaderboard card
        Ui.RoundedPanel board = new Ui.RoundedPanel(Ui.SURFACE, 18);
        board.setLayout(new BorderLayout(0, 10));
        board.setBorder(new EmptyBorder(14, 16, 12, 16));
        JPanel boardTop = new JPanel(new BorderLayout());
        boardTop.setOpaque(false);
        boardTop.add(Ui.label("LEADERBOARD", Font.BOLD, 13, Ui.MUTED), BorderLayout.WEST);
        Ui.FlatButton refresh = new Ui.FlatButton("Refresh", Ui.SURFACE_2);
        refresh.setFont(Ui.font(Font.BOLD, 12));
        refresh.setBorder(new EmptyBorder(5, 12, 5, 12));
        refresh.addActionListener(e -> {
            refreshLeaderboard();
            loadMyScore();
        });
        boardTop.add(refresh, BorderLayout.EAST);
        leaderboardRows.setOpaque(false);
        leaderboardRows.setLayout(new BoxLayout(leaderboardRows, BoxLayout.Y_AXIS));
        board.add(boardTop, BorderLayout.NORTH);
        board.add(leaderboardRows, BorderLayout.CENTER);
        board.add(boardSource, BorderLayout.SOUTH);
        showLeaderboard(Map.of());

        // Activity log card
        Ui.RoundedPanel log = new Ui.RoundedPanel(Ui.SURFACE, 18);
        log.setLayout(new BorderLayout(0, 8));
        log.setBorder(new EmptyBorder(14, 16, 14, 10));
        log.add(Ui.label("ACTIVITY LOG", Font.BOLD, 13, Ui.MUTED), BorderLayout.NORTH);
        activity.setEditable(false);
        activity.setLineWrap(true);
        activity.setWrapStyleWord(true);
        activity.setFont(Ui.mono(11));
        activity.setBackground(Ui.SURFACE);
        activity.setForeground(Ui.MUTED);
        activity.setBorder(null);
        log.add(Ui.darkScroll(activity, Ui.SURFACE), BorderLayout.CENTER);

        side.add(board, BorderLayout.NORTH);
        side.add(log, BorderLayout.CENTER);
        return side;
    }

    private static JPanel vertical() {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        return p;
    }

    /** Window icon drawn in code (purple circle with "TB"). */
    private static Image createIcon() {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = Ui.smooth(img.getGraphics());
        g.setColor(Ui.ACCENT);
        g.fillRoundRect(0, 0, 64, 64, 18, 18);
        g.setColor(Color.WHITE);
        g.setFont(Ui.font(Font.BOLD, 28));
        int w = g.getFontMetrics().stringWidth("TB");
        g.drawString("TB", (64 - w) / 2, 42);
        g.dispose();
        return img;
    }

    // ------------------------------------------------------------------ periodic update

    /** Every 250 ms on the Swing thread: countdowns, connection status, counters. */
    private void tick() {
        statusPill.setOnline(core.isConnected());
        for (TaskCard card : cards.values()) card.tick();
        tasksTitle.setText("OPEN TASKS (" + cards.size() + ")");
        queueLabel.setText(core.workerCount() + " worker threads  •  " + core.queuedCount() + " queued");
    }

    // ------------------------------------------------------------------ tasks

    private void refreshEmptyState() {
        if (cards.isEmpty()) {
            if (emptyState.getParent() != tasksPanel) tasksPanel.add(emptyState);
        } else {
            tasksPanel.remove(emptyState);
        }
        tasksPanel.revalidate();
        tasksPanel.repaint();
    }

    @Override
    public void taskOpened(ActiveTask task) {
        SwingUtilities.invokeLater(() -> {
            TaskCard card = new TaskCard(task, (number, answer) -> core.answerTask(number, answer));
            card.setAlignmentX(Component.LEFT_ALIGNMENT);
            boolean first = cards.isEmpty();
            cards.put(task.number, card);
            refreshEmptyState();
            tasksPanel.add(card);
            tasksPanel.add(Box.createVerticalStrut(14)); // spacer, removed together with the card
            tasksPanel.revalidate();
            tasksPanel.repaint();
            if (first) card.focusInput();
            if (!frame.isFocused()) frame.toFront();
            // After the layout settles, keep the oldest task (the one to answer first) in view.
            SwingUtilities.invokeLater(() -> tasksPanel.scrollRectToVisible(new Rectangle(0, 0, 1, 1)));
        });
    }

    @Override
    public void taskClosed(ActiveTask task, String answer, boolean timedOut) {
        SwingUtilities.invokeLater(() -> {
            TaskCard card = cards.remove(task.number);
            if (card == null) return;
            int index = indexOf(card);
            tasksPanel.remove(card);
            // remove the spacer that followed the card
            if (index >= 0 && index < tasksPanel.getComponentCount()
                    && !(tasksPanel.getComponent(index) instanceof TaskCard)) {
                tasksPanel.remove(index);
            }
            refreshEmptyState();
            // move the keyboard to the next open task
            cards.values().stream().filter(TaskCard::hasTextInput).findFirst().ifPresent(TaskCard::focusInput);
        });
    }

    private int indexOf(Component c) {
        Component[] all = tasksPanel.getComponents();
        for (int i = 0; i < all.length; i++) if (all[i] == c) return i;
        return -1;
    }

    // ------------------------------------------------------------------ results

    @Override
    public void resultReceived(Message m) {
        SwingUtilities.invokeLater(() -> {
            String status = String.valueOf(m.getString("status"));
            int points = m.getInt("pointsAwarded", 0);
            String correctAnswer = m.getString("correctAnswer");
            String taskId = m.getString("taskId");
            switch (status) {
                case "CORRECT" -> {
                    correct++;
                    showBanner(Ui.GREEN, "CORRECT!   +" + points + " points", "Task " + taskId + "  •  well done");
                }
                case "WRONG" -> {
                    wrong++;
                    showBanner(Ui.RED, "WRONG ANSWER", "You said \"" + m.getString("givenAnswer")
                            + "\"  •  correct answer: \"" + correctAnswer + "\"");
                }
                case "TIMEOUT" -> {
                    timeouts++;
                    showBanner(Ui.ORANGE, "TIME'S UP", "Task " + taskId + "  •  correct answer: \"" + correctAnswer + "\"");
                }
                case "TOO_LATE" -> showBanner(Ui.ORANGE, "CORRECT, BUT TOO LATE",
                        m.getString("winner") + " answered first  •  no points");
                default -> showBanner(Ui.SILVER, status.replace('_', ' '), "Task " + taskId);
            }
            updateStats();
            animateScoreTo(m.getInt("totalScore", targetScore));
            refreshLeaderboard();
        });
    }

    @Override
    public void errorReceived(String text) {
        SwingUtilities.invokeLater(() -> showBanner(Ui.RED, "NETWORK ERROR", text));
    }

    private void showBanner(Color color, String title, String detail) {
        banner.setFill(color);
        bannerTitle.setText(title);
        bannerDetail.setText(detail);
        bannerWrapper.setVisible(true);
        bannerWrapper.getParent().revalidate();
        if (bannerTimer != null) bannerTimer.stop();
        bannerTimer = new Timer(4500, e -> {
            bannerWrapper.setVisible(false);
            bannerWrapper.getParent().revalidate();
        });
        bannerTimer.setRepeats(false);
        bannerTimer.start();
    }

    private void updateStats() {
        statsLabel.setText(correct + " correct  •  " + wrong + " wrong  •  " + timeouts + " timeout");
    }

    /** Counts the score up/down smoothly instead of jumping. */
    private void animateScoreTo(int target) {
        targetScore = target;
        if (scoreAnimation != null && scoreAnimation.isRunning()) return;
        scoreAnimation = new Timer(30, e -> {
            if (displayedScore == targetScore) {
                ((Timer) e.getSource()).stop();
                return;
            }
            int diff = targetScore - displayedScore;
            int step = Math.max(1, Math.abs(diff) / 6);
            displayedScore += Integer.signum(diff) * Math.min(step, Math.abs(diff));
            scoreValue.setText(String.valueOf(displayedScore));
        });
        scoreAnimation.start();
    }

    // ------------------------------------------------------------------ leaderboard (RMI)

    /** RMI call on a background thread so the window never freezes. */
    private void refreshLeaderboard() {
        background.execute(core::refreshScoreboard);
    }

    private void loadMyScore() {
        if (!core.rmiConfigured()) return;
        background.execute(() -> {
            try {
                int score = core.myScoreViaRmi();
                SwingUtilities.invokeLater(() -> animateScoreTo(score));
            } catch (Exception e) {
                Log.warn("RMI getPlayerScore failed: " + e.getMessage());
            }
        });
    }

    @Override
    public void scoreboardReceived(Map<String, Integer> board, String source) {
        SwingUtilities.invokeLater(() -> {
            showLeaderboard(board);
            boardSource.setText("Updated " + LocalTime.now().format(CLOCK) + "  •  " + source);
            Integer mine = board.get(player);
            if (mine != null) animateScoreTo(mine);
        });
    }

    private void showLeaderboard(Map<String, Integer> board) {
        leaderboardRows.removeAll();
        if (board.isEmpty()) {
            JLabel none = Ui.label("No scores yet", Font.ITALIC, 13, Ui.MUTED);
            none.setBorder(new EmptyBorder(8, 4, 8, 4));
            leaderboardRows.add(none);
        }
        int rank = 0;
        for (Map.Entry<String, Integer> e : board.entrySet()) {
            if (++rank > 8) break;
            boolean me = e.getKey().equals(player);
            Ui.RoundedPanel row = new Ui.RoundedPanel(me ? Ui.withAlpha(Ui.ACCENT, 60) : Ui.SURFACE_2, 12);
            row.setLayout(new BorderLayout(10, 0));
            row.setBorder(new EmptyBorder(6, 8, 6, 12));
            row.add(new Ui.RankBadge(rank), BorderLayout.WEST);
            JLabel name = Ui.label(e.getKey() + (me ? "  (you)" : ""), me ? Font.BOLD : Font.PLAIN, 14,
                    me ? Ui.ACCENT_LIGHT : Ui.TEXT);
            row.add(name, BorderLayout.CENTER);
            JLabel pts = Ui.label(e.getValue() + " pts", Font.BOLD, 14, rank == 1 ? Ui.GOLD : Ui.TEXT);
            pts.setHorizontalAlignment(SwingConstants.RIGHT);
            row.add(pts, BorderLayout.EAST);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
            leaderboardRows.add(row);
            leaderboardRows.add(Box.createVerticalStrut(6));
        }
        leaderboardRows.revalidate();
        leaderboardRows.repaint();
    }

    // ------------------------------------------------------------------ activity log

    private void appendActivity(String line) {
        activity.append(line + "\n");
        int extra = activity.getLineCount() - MAX_LOG_LINES;
        if (extra > 0) {
            try {
                activity.replaceRange("", 0, activity.getLineEndOffset(extra - 1));
            } catch (BadLocationException ignored) {
                // cannot happen: extra < line count
            }
        }
        activity.setCaretPosition(activity.getDocument().getLength()); // auto-scroll
    }

    /** Panel that always takes the viewport width, so task cards wrap instead of scrolling sideways. */
    private static final class WidthTrackingPanel extends JPanel implements Scrollable {
        WidthTrackingPanel(LayoutManager layout) { super(layout); }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 18; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return r.height - 40; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }
}
