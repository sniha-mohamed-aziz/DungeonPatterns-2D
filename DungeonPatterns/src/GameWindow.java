import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;

/** Fenêtre principale : scène 2D, boutons d'action, journal de combat. */
class GameWindow extends JFrame {
    private static final Color BG = new Color(13, 18, 32);
    private static final Color PANEL = new Color(25, 34, 53);
    private static final Color GOLD = new Color(241, 190, 91);
    private static final Color WHITE = new Color(238, 242, 250);

    private final GameEngine engine;
    private final BattleScene scene;
    private final JTextArea log = new JTextArea();
    private final ActionButton[] actions = new ActionButton[4];
    private final ActionButton replay;

    GameWindow(GameEngine engine) {
        this.engine = engine;
        setTitle("Dungeon Patterns • L'Éveil du Héros");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(1100, 780);
        setMinimumSize(new Dimension(900, 640));
        setLocationRelativeTo(null);

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(BG);
        root.setBorder(new EmptyBorder(14, 18, 16, 18));
        setContentPane(root);

        scene = new BattleScene(engine);
        scene.setBorder(BorderFactory.createLineBorder(new Color(54, 67, 91)));
        root.add(scene, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 10));
        bottom.setOpaque(false);

        JPanel buttons = new JPanel(new GridLayout(1, 5, 10, 0));
        buttons.setOpaque(false);
        String[] names = {"1 · ATTAQUER", "2 · DÉFENSIF", "3 · BERSERK", "4 · FICHE"};
        Color[] colors = {GOLD, new Color(120, 180, 235), new Color(236, 110, 96), new Color(158, 190, 221)};
        for (int i = 0; i < 4; i++) {
            final int choice = i + 1;
            actions[i] = new ActionButton(names[i], colors[i]);
            actions[i].addActionListener(e -> act(choice));
            buttons.add(actions[i]);
        }
        replay = new ActionButton("↻ REJOUER", new Color(110, 220, 150));
        replay.addActionListener(e -> restart());
        buttons.add(replay);
        buttons.setPreferredSize(new Dimension(100, 46));
        bottom.add(buttons, BorderLayout.NORTH);

        log.setEditable(false);
        log.setFocusable(false);
        log.setBackground(PANEL);
        log.setForeground(WHITE);
        log.setFont(new Font("Monospaced", Font.PLAIN, 12));
        log.setBorder(new EmptyBorder(8, 12, 8, 12));
        JScrollPane scroll = new JScrollPane(log);
        scroll.setPreferredSize(new Dimension(100, 130));
        scroll.setBorder(BorderFactory.createLineBorder(new Color(54, 67, 91)));
        bottom.add(scroll, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);

        scene.setLogSink(this::appendLog);
        scene.setBusyListener(b -> updateButtons());
        loadLog();
        bindKeys();
        updateButtons();
    }

    private void act(int choice) {
        if (scene.busy()) return;
        if (choice != 4 && engine.finished()) return;
        engine.action(choice);
        updateButtons();
    }

    private void restart() {
        if (!engine.finished() || scene.busy()) return;
        engine.start();
        scene.reset();
        loadLog();
        updateButtons();
    }

    private void loadLog() {
        StringBuilder sb = new StringBuilder();
        for (String s : engine.logs()) sb.append(s).append('\n');
        log.setText(sb.toString());
        log.setCaretPosition(log.getDocument().getLength());
    }

    private void appendLog(String line) {
        log.append(line + "\n");
        log.setCaretPosition(log.getDocument().getLength());
    }

    private void updateButtons() {
        boolean idle = !scene.busy();
        boolean playing = !engine.finished();
        for (int i = 0; i < 3; i++) actions[i].setEnabled(idle && playing);
        actions[3].setEnabled(idle && playing);
        replay.setEnabled(idle && !playing);
    }

    private void bindKeys() {
        JRootPane rp = getRootPane();
        InputMap im = rp.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = rp.getActionMap();
        bind(im, am, "1", "act1", () -> act(1));
        bind(im, am, "SPACE", "act1s", () -> act(1));
        bind(im, am, "2", "act2", () -> act(2));
        bind(im, am, "3", "act3", () -> act(3));
        bind(im, am, "4", "act4", () -> act(4));
        bind(im, am, "ENTER", "replay", this::restart);
    }

    private void bind(InputMap im, ActionMap am, String key, String name, Runnable r) {
        im.put(KeyStroke.getKeyStroke(key), name);
        am.put(name, new AbstractAction() {
            public void actionPerformed(java.awt.event.ActionEvent e) { r.run(); }
        });
    }

    /** Bouton dessiné à la main : rendu identique quel que soit le look & feel. */
    private static class ActionButton extends JButton {
        private final Color color;
        private boolean hover;

        ActionButton(String text, Color color) {
            super(text);
            this.color = color;
            setFocusable(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFont(new Font("SansSerif", Font.BOLD, 14));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            boolean on = isEnabled();
            Color fill = on ? (hover ? color.brighter() : color) : new Color(46, 56, 76);
            if (on && getModel().isPressed()) fill = color.darker();
            g.setColor(fill);
            g.fill(new RoundRectangle2D.Double(0, 0, getWidth() - 1, getHeight() - 1, 14, 14));
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            g.setColor(on ? new Color(13, 18, 32) : new Color(110, 122, 148));
            g.drawString(getText(), (getWidth() - fm.stringWidth(getText())) / 2, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            g.dispose();
        }
    }
}
