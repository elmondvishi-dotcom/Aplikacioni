package solver;

import common.TaskType;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Small Swing "design system" for the Solver GUI: dark theme colors, fonts and a few
 * custom-painted components. Only standard Java (Swing) is used: nothing to install.
 */
final class Ui {

    private Ui() { }

    // ------------------------------------------------------------------ colors

    static final Color BG = new Color(0x12, 0x14, 0x1F);
    static final Color SURFACE = new Color(0x1C, 0x1F, 0x2E);
    static final Color SURFACE_2 = new Color(0x26, 0x2A, 0x3D);
    static final Color BORDER = new Color(0x33, 0x38, 0x52);
    static final Color TEXT = new Color(0xEC, 0xEE, 0xF6);
    static final Color MUTED = new Color(0x8B, 0x91, 0xAB);
    static final Color ACCENT = new Color(0x7C, 0x5C, 0xFF);
    static final Color ACCENT_LIGHT = new Color(0xA8, 0x93, 0xFF);
    static final Color GREEN = new Color(0x2E, 0xCC, 0x71);
    static final Color RED = new Color(0xFF, 0x5C, 0x6C);
    static final Color ORANGE = new Color(0xFF, 0xA9, 0x3A);
    static final Color GOLD = new Color(0xFF, 0xD1, 0x66);
    static final Color SILVER = new Color(0xC5, 0xCC, 0xD8);
    static final Color BRONZE = new Color(0xD9, 0x8C, 0x5F);

    /** Each task type gets its own color (badge + left stripe of the card). */
    static Color typeColor(TaskType type) {
        return switch (type) {
            case REVERSE_STRING -> new Color(0x4F, 0xC3, 0xF7);
            case IS_PRIME -> new Color(0xBA, 0x68, 0xC8);
            case SORT_NUMBERS -> new Color(0x4D, 0xD0, 0xA1);
            case COUNT_WORDS -> new Color(0xFF, 0xB7, 0x4D);
            case IS_PALINDROME -> new Color(0xF0, 0x62, 0x92);
            case ARITHMETIC -> new Color(0x7C, 0x9C, 0xFF);
        };
    }

    static Color withAlpha(Color c, int alpha) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha);
    }

    static Color lighter(Color c, double amount) {
        return new Color(
                (int) (c.getRed() + (255 - c.getRed()) * amount),
                (int) (c.getGreen() + (255 - c.getGreen()) * amount),
                (int) (c.getBlue() + (255 - c.getBlue()) * amount));
    }

    // ------------------------------------------------------------------ fonts

    private static final Set<String> AVAILABLE_FONTS = new HashSet<>(Arrays.asList(
            GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
    private static final String SANS = pickFont("Segoe UI", "Helvetica Neue", "Arial", Font.SANS_SERIF);
    private static final String MONO = pickFont("Cascadia Mono", "Consolas", "Menlo", Font.MONOSPACED);

    private static String pickFont(String... names) {
        for (String n : names) if (AVAILABLE_FONTS.contains(n)) return n;
        return names[names.length - 1];
    }

    static Font font(int style, int size) { return new Font(SANS, style, size); }

    static Font mono(int size) { return new Font(MONO, Font.PLAIN, size); }

    static JLabel label(String text, int style, int size, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(font(style, size));
        l.setForeground(color);
        return l;
    }

    static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return g2;
    }

    /** Scroll pane without borders and with a slim dark scrollbar. */
    static JScrollPane darkScroll(JComponent view, Color background) {
        JScrollPane sp = new JScrollPane(view);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setOpaque(false);
        sp.getViewport().setBackground(background);
        sp.getVerticalScrollBar().setUI(new DarkScrollBarUI());
        sp.getVerticalScrollBar().setPreferredSize(new Dimension(10, 0));
        sp.getVerticalScrollBar().setUnitIncrement(18);
        sp.getVerticalScrollBar().setOpaque(false);
        sp.getHorizontalScrollBar().setUI(new DarkScrollBarUI());
        return sp;
    }

    // ------------------------------------------------------------------ components

    /** Panel with rounded corners and an optional border color. */
    static class RoundedPanel extends JPanel {
        private Color fill;
        private Color borderColor;
        private final int radius;

        RoundedPanel(Color fill, int radius) {
            this.fill = fill;
            this.radius = radius;
            setOpaque(false);
        }

        void setFill(Color fill) { this.fill = fill; repaint(); }

        void setBorderColor(Color c) { this.borderColor = c; repaint(); }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), radius, radius);
            if (borderColor != null) {
                g2.setColor(borderColor);
                g2.setStroke(new BasicStroke(1.5f));
                g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, radius, radius);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** Flat rounded button with hover and pressed effects. */
    static final class FlatButton extends JButton {
        private Color base;
        private boolean hover;

        FlatButton(String text, Color base) {
            super(text);
            this.base = base;
            setFont(font(Font.BOLD, 13));
            setForeground(Color.WHITE);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(9, 18, 9, 18));
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
        }

        void setBase(Color c) { base = c; repaint(); }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            Color c = !isEnabled() ? BORDER
                    : getModel().isPressed() ? base.darker()
                    : hover ? lighter(base, 0.15) : base;
            g2.setColor(c);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** Text field with rounded dark background, focus ring and placeholder text. */
    static final class HintField extends JTextField {
        private final String hint;
        private boolean focused;

        HintField(String hint) {
            this.hint = hint;
            setOpaque(false);
            setFont(font(Font.PLAIN, 15));
            setForeground(TEXT);
            setCaretColor(TEXT);
            setSelectionColor(ACCENT);
            setSelectedTextColor(Color.WHITE);
            setBorder(new EmptyBorder(9, 12, 9, 12));
            addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) { focused = true; repaint(); }
                @Override public void focusLost(FocusEvent e) { focused = false; repaint(); }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            g2.setColor(isEnabled() ? SURFACE_2 : SURFACE);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            g2.setColor(focused ? ACCENT : BORDER);
            g2.setStroke(new BasicStroke(focused ? 2f : 1f));
            g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 12, 12);
            g2.dispose();
            super.paintComponent(g);
            if (getText().isEmpty() && hint != null) {
                Graphics2D h = smooth(g);
                h.setColor(MUTED);
                h.setFont(getFont().deriveFont(Font.ITALIC));
                FontMetrics fm = h.getFontMetrics();
                h.drawString(hint, getInsets().left, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
                h.dispose();
            }
        }
    }

    /** Countdown bar: green, then orange, then red as time runs out. */
    static final class TimeBar extends JComponent {
        private double fraction = 1.0;

        TimeBar() { setPreferredSize(new Dimension(100, 8)); }

        void setFraction(double f) {
            fraction = Math.max(0, Math.min(1, f));
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            int h = getHeight();
            g2.setColor(SURFACE_2);
            g2.fillRoundRect(0, 0, getWidth(), h, h, h);
            g2.setColor(fraction > 0.5 ? GREEN : fraction > 0.2 ? ORANGE : RED);
            int w = (int) Math.round(getWidth() * fraction);
            if (w > 0) g2.fillRoundRect(0, 0, Math.max(w, h), h, h, h);
            g2.dispose();
        }
    }

    /** Rounded label with a tinted background (task type badge). */
    static final class Pill extends JLabel {
        private final Color color;

        Pill(String text, Color color) {
            super(text);
            this.color = color;
            setFont(font(Font.BOLD, 11));
            setForeground(color);
            setBorder(new EmptyBorder(4, 10, 4, 10));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            g2.setColor(withAlpha(color, 45));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** ONLINE / OFFLINE indicator with a colored dot. */
    static final class StatusPill extends JComponent {
        private boolean online;

        StatusPill() {
            setPreferredSize(new Dimension(118, 32));
            setFont(font(Font.BOLD, 12));
        }

        void setOnline(boolean value) {
            if (online != value) {
                online = value;
                repaint();
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            Color c = online ? GREEN : RED;
            g2.setColor(withAlpha(c, 40));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
            g2.setColor(c);
            g2.fillOval(14, getHeight() / 2 - 5, 10, 10);
            g2.setFont(getFont());
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(online ? "ONLINE" : "OFFLINE", 32, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            g2.dispose();
        }
    }

    /** Circle with the leaderboard rank (gold, silver, bronze for the top three). */
    static final class RankBadge extends JComponent {
        private final int rank;

        RankBadge(int rank) {
            this.rank = rank;
            setPreferredSize(new Dimension(30, 30));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            Color c = switch (rank) {
                case 1 -> GOLD;
                case 2 -> SILVER;
                case 3 -> BRONZE;
                default -> SURFACE_2;
            };
            int d = Math.min(getWidth(), getHeight()) - 2;
            g2.setColor(c);
            g2.fillOval(1, (getHeight() - d) / 2, d, d);
            g2.setColor(rank <= 3 ? BG : TEXT);
            g2.setFont(font(Font.BOLD, 13));
            FontMetrics fm = g2.getFontMetrics();
            String s = String.valueOf(rank);
            g2.drawString(s, 1 + (d - fm.stringWidth(s)) / 2, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            g2.dispose();
        }
    }

    /** Slim rounded scrollbar without arrow buttons. */
    static final class DarkScrollBarUI extends BasicScrollBarUI {
        @Override
        protected void configureScrollBarColors() {
            thumbColor = BORDER;
            trackColor = new Color(0, 0, 0, 0);
        }

        @Override protected JButton createDecreaseButton(int orientation) { return zeroButton(); }
        @Override protected JButton createIncreaseButton(int orientation) { return zeroButton(); }

        private static JButton zeroButton() {
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(0, 0));
            b.setMinimumSize(new Dimension(0, 0));
            b.setMaximumSize(new Dimension(0, 0));
            return b;
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
            // transparent track
        }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
            if (r.isEmpty()) return;
            Graphics2D g2 = smooth(g);
            g2.setColor(isThumbRollover() ? MUTED : BORDER);
            g2.fillRoundRect(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 8, 8);
            g2.dispose();
        }
    }
}
