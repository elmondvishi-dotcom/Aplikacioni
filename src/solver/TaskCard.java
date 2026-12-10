package solver;

import common.Task;
import common.TaskType;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.RoundRectangle2D;
import java.util.function.BiPredicate;

/**
 * One open task in the GUI: type badge, question, countdown bar and answer input.
 * Yes/no tasks get two big YES / NO buttons instead of a text field.
 * Created and updated on the Swing thread only.
 */
final class TaskCard extends Ui.RoundedPanel {

    private static final int RADIUS = 18;

    private final ActiveTask active;
    private final Color typeColor;
    private final BiPredicate<Integer, String> submitter;
    private final JLabel timeLabel = Ui.label("", Font.BOLD, 16, Ui.TEXT);
    private final Ui.TimeBar timeBar = new Ui.TimeBar();
    private final JLabel statusLabel = Ui.label(" ", Font.ITALIC, 12, Ui.MUTED);
    private Ui.HintField field;
    private Ui.FlatButton[] buttons;
    private boolean submitted;

    /**
     * @param submitter called with (task number, answer); returns false if the task is no longer open
     */
    TaskCard(ActiveTask active, BiPredicate<Integer, String> submitter) {
        super(Ui.SURFACE, RADIUS);
        this.active = active;
        this.submitter = submitter;
        Task task = active.task;
        this.typeColor = Ui.typeColor(task.type());

        setLayout(new BorderLayout(0, 12));
        setBorder(new EmptyBorder(14, 24, 16, 20));

        // --- top row: badge, number | points, seconds
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        left.add(new Ui.Pill(task.type().name().replace('_', ' '), typeColor));
        left.add(Ui.label("#" + active.number, Font.BOLD, 13, Ui.MUTED));
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 0));
        right.setOpaque(false);
        right.add(Ui.label("+" + task.points() + " pts", Font.BOLD, 13, Ui.GOLD));
        right.add(timeLabel);
        top.add(left, BorderLayout.WEST);
        top.add(right, BorderLayout.EAST);

        // --- middle: instruction, question, countdown
        JPanel middle = new JPanel();
        middle.setOpaque(false);
        middle.setLayout(new BoxLayout(middle, BoxLayout.Y_AXIS));
        JLabel instruction = Ui.label(task.type().instruction(), Font.PLAIN, 13, Ui.MUTED);
        JTextArea question = new JTextArea(task.content());
        question.setFont(Ui.font(Font.BOLD, 22));
        question.setForeground(Ui.TEXT);
        question.setOpaque(false);
        question.setEditable(false);
        question.setFocusable(false);
        question.setLineWrap(true);
        question.setWrapStyleWord(true);
        question.setBorder(null);
        for (JComponent c : new JComponent[] {instruction, question, timeBar}) c.setAlignmentX(Component.LEFT_ALIGNMENT);
        middle.add(instruction);
        middle.add(Box.createVerticalStrut(6));
        middle.add(question);
        middle.add(Box.createVerticalStrut(12));
        middle.add(timeBar);
        timeBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 8));

        // --- bottom: answer input
        JPanel bottom = new JPanel(new BorderLayout(10, 6));
        bottom.setOpaque(false);
        if (task.type() == TaskType.IS_PRIME || task.type() == TaskType.IS_PALINDROME) {
            Ui.FlatButton yes = new Ui.FlatButton("YES", Ui.GREEN);
            Ui.FlatButton no = new Ui.FlatButton("NO", Ui.RED);
            yes.setPreferredSize(new Dimension(120, 40));
            no.setPreferredSize(new Dimension(120, 40));
            yes.addActionListener(e -> submit("yes"));
            no.addActionListener(e -> submit("no"));
            buttons = new Ui.FlatButton[] {yes, no};
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
            row.setOpaque(false);
            row.add(yes);
            row.add(no);
            bottom.add(row, BorderLayout.CENTER);
        } else {
            field = new Ui.HintField(hintFor(task.type()));
            Ui.FlatButton send = new Ui.FlatButton("Submit", Ui.ACCENT);
            send.setPreferredSize(new Dimension(110, 40));
            field.addActionListener(e -> submit(field.getText()));   // Enter key
            send.addActionListener(e -> submit(field.getText()));
            buttons = new Ui.FlatButton[] {send};
            bottom.add(field, BorderLayout.CENTER);
            bottom.add(send, BorderLayout.EAST);
        }
        bottom.add(statusLabel, BorderLayout.SOUTH);

        add(top, BorderLayout.NORTH);
        add(middle, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);
        tick();
    }

    int number() { return active.number; }

    /** Puts the keyboard cursor into the answer field (if this card has one). */
    void focusInput() {
        if (field != null && !submitted) field.requestFocusInWindow();
    }

    boolean hasTextInput() { return field != null; }

    private static String hintFor(TaskType type) {
        return switch (type) {
            case REVERSE_STRING -> "Type the text backwards and press Enter";
            case SORT_NUMBERS -> "e.g.  3 7 19 42 88";
            case COUNT_WORDS -> "Number of words";
            case ARITHMETIC -> "The result";
            default -> "Your answer";
        };
    }

    private void submit(String text) {
        if (submitted || text == null || text.isBlank()) return;
        if (!submitter.test(active.number, text.trim())) {
            statusLabel.setText("This task is already closed.");
            return;
        }
        submitted = true;
        if (field != null) field.setEnabled(false);
        for (Ui.FlatButton b : buttons) b.setEnabled(false);
        statusLabel.setText("Answer sent: \"" + text.trim() + "\" - waiting for the result...");
    }

    /** Called about 4 times per second to update the countdown. */
    void tick() {
        long total = active.task.timeLimitSeconds() * 1000L;
        long left = Math.max(0, total - (System.currentTimeMillis() - active.startMillis));
        timeBar.setFraction((double) left / total);
        long seconds = (left + 999) / 1000;
        timeLabel.setText(seconds + "s");
        double f = (double) left / total;
        timeLabel.setForeground(f > 0.5 ? Ui.TEXT : f > 0.2 ? Ui.ORANGE : Ui.RED);
        // Red blinking border during the last 5 seconds.
        boolean urgent = !submitted && left <= 5000 && (System.currentTimeMillis() / 300) % 2 == 0;
        setBorderColor(urgent ? Ui.RED : null);
    }

    @Override
    public Dimension getMaximumSize() {
        // Full width, but never taller than needed (cards stack at the top in a BoxLayout).
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        // Colored stripe on the left edge, clipped to the rounded shape.
        Graphics2D g2 = Ui.smooth(g);
        g2.clip(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), RADIUS, RADIUS));
        g2.setColor(typeColor);
        g2.fillRect(0, 0, 6, getHeight());
        g2.dispose();
    }
}
