import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/**
 * Scène de combat 2D (style pixel-art) dessinée avec Java2D.
 *
 * Le monde est rendu dans une petite image 384x160 puis agrandi sans lissage
 * (effet "pixel"). Le HUD et les textes flottants sont dessinés en pleine
 * résolution par-dessus. La scène rejoue, dans l'ordre et avec des animations,
 * les événements {@link Fx} émis par {@link GameEngine}.
 */
class BattleScene extends JPanel {

    /* ---------- dimensions du monde (en pixels "logiques") ---------- */
    static final int W = 384, H = 160;
    private static final int WALL_BOTTOM = 104;
    private static final int GROUND = 128;
    private static final int HERO_X = 96;
    private static final int ENEMY_X = 290;
    private static final double HERO_LUNGE = 0.55;
    private static final double ENEMY_LUNGE = 0.70;
    private static final int[] ENEMY_HEIGHT = {38, 58, 70};

    /* ---------- palettes par étage ---------- */
    private static final Color[] WALL = {rgb(82, 84, 100), rgb(52, 84, 90), rgb(92, 52, 80)};
    private static final Color[] MORTAR = {rgb(38, 40, 52), rgb(24, 42, 48), rgb(46, 24, 40)};
    private static final Color[] FLOOR = {rgb(84, 78, 74), rgb(50, 76, 80), rgb(76, 42, 58)};
    private static final Color[] GROUT = {rgb(44, 41, 44), rgb(26, 44, 50), rgb(40, 22, 32)};
    private static final Color[] TORCH = {rgb(255, 172, 64), rgb(110, 238, 212), rgb(255, 96, 76)};

    private static final Color BG = rgb(7, 9, 16);
    private static final Color GOLD = rgb(241, 190, 91);
    private static final Color WHITE = rgb(238, 242, 250);

    /* ---------- classes internes ---------- */
    private static final class Particle {
        double x, y, vx, vy, life, max, gravity;
        int size;
        Color color;
        boolean homing;
        double sx, sy, tx, ty;
    }

    private static final class FloatText {
        double x, y, vy, life, max;
        String text;
        Color color;
        int size;
    }

    private static final class Slash {
        double x, y, life, max;
        Color color;
    }

    private static final class Scheduled {
        double t;
        final Runnable action;
        Scheduled(double t, Runnable action) { this.t = t; this.action = action; }
    }

    /* ---------- état technique ---------- */
    private final GameEngine engine;
    private final BufferedImage canvas = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
    private final BufferedImage[] backgrounds = new BufferedImage[3];
    private final Random rng = new Random();
    private final Timer timer;
    private long lastNano = System.nanoTime();
    private double time;

    private final ArrayDeque<Fx> queue = new ArrayDeque<>();
    private final List<Scheduled> scheduled = new ArrayList<>();
    private final List<Particle> particles = new ArrayList<>();
    private final List<FloatText> texts = new ArrayList<>();
    private final List<Slash> slashes = new ArrayList<>();
    private double wait;
    private boolean lastBusy;
    private Consumer<Boolean> busyListener;
    private Consumer<String> logSink;

    /* ---------- état affiché (synchronisé avec les événements) ---------- */
    private int floorNo = 1;
    private String enemyName = "";
    private int enemyMax = 1, shownEnemyHp = 1, shownHeroHp = 100;
    private double ghostEnemy = 1, ghostHero = 100;
    private int shownGear, shownAtk, shownDef, shownScore;
    private String heroState = "NORMAL";
    private boolean enemyVisible = true, victory, heroDying;
    private int ended;            // 0 = en cours, 1 = victoire, 2 = défaite
    private double endT;
    private double enemyDying = -1, enemyAppear = 1, heroDeadT;
    private double heroLungeT = -1, enemyLungeT = -1;
    private boolean lastCrit;
    private double heroFlash, enemyFlash, shake, fade, fadeSpeed;
    private double bannerT = 99, bannerDur = 2;
    private String bannerTitle = "", bannerSub = "";
    private Color bannerColor = GOLD;
    private double fxClock, auraClock, rageClock, ambientClock, enemyClock;
    private double heroTipX = HERO_X + 14, heroTipY = GROUND - 40;
    private Item lootItem;
    private double lootT = -1;

    /* ---------- rendu ---------- */
    private double tintAmt;
    private Color tintColor = Color.WHITE;
    private double scale = 2.5;
    private int originX, originY, drawW, drawH;

    private enum Item { SWORD, SHIELD, AURA }

    BattleScene(GameEngine engine) {
        this.engine = engine;
        setPreferredSize(new Dimension(990, 420));
        setBackground(BG);
        setDoubleBuffered(true);
        for (int i = 0; i < 3; i++) backgrounds[i] = buildBackground(i + 1);
        engine.addFxListener(this::enqueue);
        reset();
        timer = new Timer(16, e -> {
            long now = System.nanoTime();
            double dt = Math.min(0.05, (now - lastNano) / 1e9);
            lastNano = now;
            step(dt);
            repaint();
        });
        timer.start();
    }

    void setBusyListener(Consumer<Boolean> l) { busyListener = l; }
    void setLogSink(Consumer<String> l) { logSink = l; }

    boolean busy() { return !queue.isEmpty() || wait > 0 || !scheduled.isEmpty() || fade > 0.01 && fadeSpeed != 0; }

    /** Remet la scène dans l'état actuel du moteur (démarrage / nouvelle partie). */
    void reset() {
        queue.clear();
        scheduled.clear();
        particles.clear();
        texts.clear();
        slashes.clear();
        wait = 0;
        Hero h = engine.hero();
        Enemy e = engine.enemy();
        floorNo = engine.floor();
        enemyName = e.name;
        enemyMax = e.maxHp;
        shownEnemyHp = e.hp;
        ghostEnemy = e.hp;
        shownHeroHp = h.hp();
        ghostHero = h.hp();
        shownGear = h.gearLevel();
        shownAtk = h.atk();
        shownDef = h.def();
        shownScore = engine.score();
        heroState = h.stateName();
        enemyVisible = true;
        victory = false;
        heroDying = false;
        ended = 0;
        endT = 0;
        enemyDying = -1;
        enemyAppear = 0;
        heroDeadT = 0;
        heroLungeT = -1;
        enemyLungeT = -1;
        heroFlash = enemyFlash = shake = 0;
        lootT = -1;
        fade = 1;
        fadeSpeed = -2.2;
        banner("ÉTAGE " + floorNo + " / 3", enemyName, GOLD, 2.4);
    }

    private void enqueue(Fx f) { queue.add(f); }

    /* ====================================================================
     *                       SIMULATION (mise à jour)
     * ==================================================================== */

    void step(double dt) {
        time += dt;

        for (Scheduled s : new ArrayList<>(scheduled)) {
            s.t -= dt;
            if (s.t <= 0) {
                scheduled.remove(s);
                s.action.run();
            }
        }

        wait -= dt;
        while (wait <= 0 && !queue.isEmpty()) {
            wait = Math.max(0, begin(queue.poll()) + Math.min(0, wait));
        }
        if (queue.isEmpty() && wait < 0) wait = 0;

        boolean b = busy();
        if (b != lastBusy) {
            lastBusy = b;
            if (busyListener != null) busyListener.accept(b);
        }

        if (heroLungeT >= 0) { heroLungeT += dt; if (heroLungeT > HERO_LUNGE) heroLungeT = -1; }
        if (enemyLungeT >= 0) { enemyLungeT += dt; if (enemyLungeT > ENEMY_LUNGE) enemyLungeT = -1; }
        if (enemyDying >= 0) enemyDying += dt;
        if (enemyAppear < 1) {
            double before = enemyAppear;
            enemyAppear = Math.min(1, enemyAppear + dt / 0.7);
            if (before < 1 && enemyAppear >= 1) landEffect();
        }
        if (heroDying) heroDeadT += dt;
        if (ended != 0) endT += dt;
        if (lootT >= 0) { lootT += dt; if (lootT > 0.8) lootT = -1; }
        heroFlash = Math.max(0, heroFlash - dt);
        enemyFlash = Math.max(0, enemyFlash - dt);
        shake = Math.max(0, shake - dt * 14);
        bannerT += dt;
        fade = Math.max(0, Math.min(1, fade + fadeSpeed * dt));
        if (fade <= 0 || fade >= 1) {
            if (fade <= 0) fadeSpeed = 0;
        }

        ghostHero = shownHeroHp < ghostHero ? Math.max(shownHeroHp, ghostHero - 38 * dt) : shownHeroHp;
        ghostEnemy = shownEnemyHp < ghostEnemy ? Math.max(shownEnemyHp, ghostEnemy - enemyMax * 0.6 * dt) : shownEnemyHp;

        ambientEffects(dt);
        updateParticles(dt);
        updateTexts(dt);
        for (Iterator<Slash> it = slashes.iterator(); it.hasNext(); ) {
            Slash s = it.next();
            s.life -= dt;
            if (s.life <= 0) it.remove();
        }
    }

    /** Démarre un événement ; renvoie le temps (s) avant le suivant. */
    private double begin(Fx f) {
        switch (f.type()) {
            case "LOG":
                if (logSink != null) logSink.accept(f.s());
                return 0;

            case "STRIKE": {
                heroLungeT = 0;
                final int dmg = f.a(), hpAfter = f.b();
                final boolean rage = f.c() == 2;
                after(0.22, () -> {
                    shownEnemyHp = hpAfter;
                    enemyFlash = 0.22;
                    shake = rage ? 7 : 4;
                    double ex = ENEMY_X - 14, ey = enemyCenterY();
                    Color c = shownGear >= 1 ? rgb(255, 150, 50) : rgb(235, 240, 255);
                    burst(ex, ey, rage ? 22 : 14, c, 120);
                    if (shownGear >= 1) burst(ex, ey, 8, rgb(255, 220, 110), 90);
                    slash(ex - 6, ey, shownGear >= 1 ? rgb(255, 190, 90) : WHITE);
                    floatText(ex, ey - 24, "-" + dmg, rage ? rgb(255, 96, 80) : rgb(255, 214, 110), rage ? 30 : 24);
                    if (rage) floatText(ex, ey - 44, "RAGE x2", rgb(255, 120, 90), 15);
                });
                return HERO_LUNGE;
            }

            case "ENEMY_ATTACK":
                enemyLungeT = 0;
                lastCrit = f.b() == 1;
                return ENEMY_LUNGE * 0.4;

            case "HURT": {
                shownHeroHp = f.b();
                heroFlash = 0.25;
                double hx = HERO_X, hy = GROUND - 20;
                if (f.a() > 0) {
                    shake = lastCrit ? 10 : 6;
                    burst(hx, hy, 14, rgb(230, 70, 80), 110);
                    floatText(hx, hy - 30, "-" + f.a(), rgb(255, 92, 100), 26);
                    if (lastCrit) floatText(hx, hy - 52, "CRITIQUE !", rgb(255, 214, 90), 16);
                } else {
                    shake = 2;
                    burst(hx + 16, hy, 10, rgb(130, 200, 255), 90);
                    floatText(hx, hy - 30, "BLOQUÉ", rgb(140, 205, 255), 20);
                }
                return 0.45;
            }

            case "HEAL": {
                shownHeroHp = f.b();
                double hx = HERO_X, hy = GROUND - 20;
                if (f.c() == 1) {
                    for (int i = 0; i < 9; i++) {
                        Particle p = spark(ENEMY_X - 12, enemyCenterY(), 0, 0, 0.7 + rng.nextDouble() * 0.3, 2, rgb(220, 50, 100), 0);
                        p.homing = true;
                        p.sx = ENEMY_X - 12 + rng.nextGaussian() * 6;
                        p.sy = enemyCenterY() + rng.nextGaussian() * 10;
                        p.tx = hx;
                        p.ty = hy;
                        p.vx = rng.nextGaussian() * 12;
                        p.vy = 10 + rng.nextDouble() * 20;
                    }
                } else {
                    for (int i = 0; i < 8; i++)
                        spark(hx + rng.nextGaussian() * 8, hy + 10, rng.nextGaussian() * 8, -20 - rng.nextDouble() * 25,
                                0.8, 2, rgb(110, 240, 160), 0);
                }
                if (f.a() > 0) floatText(hx + 14, hy - 38, "+" + f.a(), rgb(110, 240, 160), 20);
                return 0.25;
            }

            case "STATE": {
                String prev = heroState;
                heroState = f.s();
                double hx = HERO_X, hy = GROUND - 20;
                switch (heroState) {
                    case "BERSERKER":
                        shake = 6;
                        burst(hx, hy, 26, rgb(255, 100, 60), 140);
                        floatText(hx, hy - 48, "BERSERK !", rgb(255, 100, 80), 22);
                        return 0.4;
                    case "ÉTOURDI":
                        floatText(hx, hy - 48, "ÉTOURDI !", rgb(255, 226, 90), 20);
                        return 0.4;
                    case "DÉFENSIF":
                        burst(hx + 8, hy, 14, rgb(130, 200, 255), 80);
                        floatText(hx, hy - 48, "GARDE", rgb(140, 205, 255), 18);
                        return 0.35;
                    default:
                        if (prev.equals("DÉFENSIF")) burst(hx + 10, hy, 12, rgb(160, 215, 255), 70);
                        return 0;
                }
            }

            case "ENEMY_DEAD": {
                enemyDying = 0;
                enemyFlash = 0.2;
                shownScore += f.a();
                shownEnemyHp = 0;
                Color c = floorColor(floorNo);
                burst(ENEMY_X, enemyCenterY(), 40, c, 100);
                floatText(ENEMY_X, enemyCenterY() - 40, "+" + f.a(), GOLD, 26);
                shake = 8;
                return 1.15;
            }

            case "EQUIP": {
                final int atk = f.a(), def = f.b(), level = f.c();
                final String name = f.s();
                lootItem = level == 1 ? Item.SWORD : level == 2 ? Item.SHIELD : Item.AURA;
                lootT = 0;
                enemyVisible = false;
                after(0.8, () -> {
                    shownGear = level;
                    shownAtk = atk;
                    shownDef = def;
                    heroFlash = 0.3;
                    Color c = level == 1 ? rgb(255, 180, 70) : level == 2 ? rgb(120, 180, 255) : rgb(230, 70, 130);
                    burst(HERO_X, GROUND - 20, 30, c, 130);
                    banner("NOUVEAU BUTIN", name, c, 1.8);
                });
                return 1.5;
            }

            case "SPAWN": {
                final int fl = f.a(), mx = f.b();
                final String name = f.s();
                fadeSpeed = 3.2;
                after(0.42, () -> {
                    floorNo = fl;
                    enemyName = name;
                    enemyMax = mx;
                    shownEnemyHp = mx;
                    ghostEnemy = mx;
                    enemyVisible = true;
                    enemyDying = -1;
                    enemyAppear = 0;
                    fadeSpeed = -2.4;
                    banner("ÉTAGE " + fl + " / 3", name, GOLD, 2.4);
                });
                return 1.35;
            }

            case "VICTORY":
                victory = true;
                ended = 1;
                endT = 0;
                for (int i = 0; i < 90; i++) {
                    Color[] cols = {GOLD, rgb(120, 220, 255), rgb(255, 110, 140), rgb(130, 240, 160)};
                    spark(rng.nextDouble() * W, -rng.nextDouble() * 40, rng.nextGaussian() * 14, 30 + rng.nextDouble() * 40,
                            3 + rng.nextDouble() * 2, 2, cols[rng.nextInt(cols.length)], 10);
                }
                return 1.2;

            case "DEFEAT":
                heroDying = true;
                ended = 2;
                endT = 0;
                shake = 8;
                return 1.2;

            default:
                return 0;
        }
    }

    private void after(double delay, Runnable r) { scheduled.add(new Scheduled(delay, r)); }

    private void banner(String title, String sub, Color c, double dur) {
        bannerTitle = title;
        bannerSub = sub;
        bannerColor = c;
        bannerDur = dur;
        bannerT = 0;
    }

    private void landEffect() {
        shake = Math.max(shake, 5);
        for (int i = 0; i < 16; i++)
            spark(ENEMY_X + rng.nextGaussian() * 14, GROUND, rng.nextGaussian() * 40, -10 - rng.nextDouble() * 25,
                    0.6, 2, rgb(160, 150, 140), 60);
    }

    private double enemyCenterY() {
        int idx = Math.max(0, Math.min(2, floorNo - 1));
        return GROUND - ENEMY_HEIGHT[idx] / 2.0 - (idx == 0 ? 4 : 0);
    }

    private Color floorColor(int f) {
        return f == 1 ? rgb(110, 230, 160) : f == 2 ? rgb(255, 160, 60) : rgb(190, 90, 230);
    }

    /* ---------- particules ---------- */

    private Particle spark(double x, double y, double vx, double vy, double life, int size, Color c, double gravity) {
        if (particles.size() > 700) return new Particle();
        Particle p = new Particle();
        p.x = x; p.y = y; p.vx = vx; p.vy = vy;
        p.life = p.max = life;
        p.size = size;
        p.color = c;
        p.gravity = gravity;
        particles.add(p);
        return p;
    }

    private void burst(double x, double y, int n, Color c, double speed) {
        for (int i = 0; i < n; i++) {
            double a = rng.nextDouble() * Math.PI * 2, v = speed * (0.3 + rng.nextDouble() * 0.7);
            spark(x, y, Math.cos(a) * v, Math.sin(a) * v - 20, 0.4 + rng.nextDouble() * 0.5,
                    rng.nextInt(3) == 0 ? 2 : 1, c, 140);
        }
    }

    private void slash(double x, double y, Color c) {
        Slash s = new Slash();
        s.x = x; s.y = y; s.life = s.max = 0.22; s.color = c;
        slashes.add(s);
    }

    private void floatText(double x, double y, String s, Color c, int size) {
        FloatText t = new FloatText();
        t.x = x; t.y = y; t.vy = -22; t.life = t.max = 1.1; t.text = s; t.color = c; t.size = size;
        texts.add(t);
    }

    private void updateParticles(double dt) {
        for (Iterator<Particle> it = particles.iterator(); it.hasNext(); ) {
            Particle p = it.next();
            p.life -= dt;
            if (p.life <= 0) { it.remove(); continue; }
            if (p.homing) {
                double k = 1 - p.life / p.max;
                k = k * k * (3 - 2 * k);
                p.x = lerp(p.sx, p.tx, k) + Math.sin(k * Math.PI) * p.vx;
                p.y = lerp(p.sy, p.ty, k) - Math.sin(k * Math.PI) * p.vy;
            } else {
                p.vy += p.gravity * dt;
                p.x += p.vx * dt;
                p.y += p.vy * dt;
            }
        }
    }

    private void updateTexts(double dt) {
        for (Iterator<FloatText> it = texts.iterator(); it.hasNext(); ) {
            FloatText t = it.next();
            t.life -= dt;
            t.y += t.vy * dt;
            t.vy *= 0.96;
            if (t.life <= 0) it.remove();
        }
    }

    /** Particules d'ambiance et d'équipement (flammes, aura, rage...). */
    private void ambientEffects(double dt) {
        ambientClock += dt;
        while (ambientClock > 0.18) {
            ambientClock -= 0.18;
            spark(rng.nextDouble() * W, 20 + rng.nextDouble() * 90, rng.nextGaussian() * 3, -2 - rng.nextDouble() * 3,
                    4, 1, rgb(190, 190, 210), 0).color = new Color(190, 190, 215, 150);
        }
        if (heroDying) return;

        fxClock += dt;
        while (fxClock > 0.05) {
            fxClock -= 0.05;
            if (shownGear >= 1 && !heroDying) {
                spark(heroTipX + rng.nextGaussian() * 1.5, heroTipY + rng.nextGaussian() * 1.5, rng.nextGaussian() * 6,
                        -14 - rng.nextDouble() * 14, 0.45, 1, rng.nextBoolean() ? rgb(255, 170, 60) : rgb(255, 90, 40), 0);
            }
        }
        auraClock += dt;
        while (auraClock > 0.1) {
            auraClock -= 0.1;
            if (shownGear >= 3 && !heroDying)
                spark(HERO_X + rng.nextGaussian() * 9, GROUND - 4 - rng.nextDouble() * 10, rng.nextGaussian() * 3,
                        -16 - rng.nextDouble() * 12, 0.9, 1, rgb(220, 60, 120), 0);
        }
        rageClock += dt;
        while (rageClock > 0.06) {
            rageClock -= 0.06;
            if (heroState.equals("BERSERKER") && !heroDying)
                spark(HERO_X + rng.nextGaussian() * 8, GROUND - 6 - rng.nextDouble() * 20, rng.nextGaussian() * 6,
                        -20 - rng.nextDouble() * 20, 0.5, rng.nextInt(3) == 0 ? 2 : 1,
                        rng.nextBoolean() ? rgb(255, 80, 50) : rgb(255, 160, 60), 0);
        }
        enemyClock += dt;
        while (enemyClock > 0.12) {
            enemyClock -= 0.12;
            if (!enemyVisible || enemyDying >= 0) continue;
            double ex = ENEMY_X + rng.nextGaussian() * 10, ey = enemyCenterY() + rng.nextGaussian() * 14;
            if (floorNo == 1) spark(ex, ey + 10, 0, -14, 1, 1, rgb(130, 255, 190), 0);
            else if (floorNo == 2) spark(ex, ey, rng.nextGaussian() * 8, -20, 0.6, 1, rgb(255, 150, 50), 0);
            else spark(ex, ey + 10, rng.nextGaussian() * 6, -10, 1.1, 2, rgb(90, 40, 130), 0);
        }
    }

    /* ====================================================================
     *                         DÉCOR (pré-rendu)
     * ==================================================================== */

    private BufferedImage buildBackground(int f) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        Random r = new Random(4242 + f);
        Color wall = WALL[f - 1], mortar = MORTAR[f - 1];

        g.setColor(mortar);
        g.fillRect(0, 0, W, WALL_BOTTOM);
        for (int row = 0; row < WALL_BOTTOM / 8; row++) {
            int y = row * 8, shift = row % 2 == 0 ? 0 : 8;
            for (int x = -shift; x < W; x += 16) {
                int v = r.nextInt(21) - 10;
                Color c = shade(wall, v);
                g.setColor(c);
                g.fillRect(x + 1, y + 1, 15, 7);
                g.setColor(shade(c, 12));
                g.fillRect(x + 1, y + 1, 15, 1);
                g.setColor(shade(c, -14));
                g.fillRect(x + 1, y + 7, 15, 1);
            }
        }
        g.setPaint(new GradientPaint(0, 0, new Color(0, 0, 0, 170), 0, 46, new Color(0, 0, 0, 0)));
        g.fillRect(0, 0, W, 46);
        g.setPaint(new GradientPaint(0, 80, new Color(0, 0, 0, 0), 0, WALL_BOTTOM, new Color(0, 0, 0, 110)));
        g.fillRect(0, 80, W, WALL_BOTTOM - 80);

        decorateWall(g, f, r);
        drawDoorway(g, f, r);

        /* sol en perspective */
        g.setColor(FLOOR[f - 1]);
        g.fillRect(0, WALL_BOTTOM, W, H - WALL_BOTTOM);
        int[] ys = {WALL_BOTTOM, 110, 118, 130, 146, 168};
        double vpY = 58;
        for (int i = 0; i < ys.length - 1; i++) {
            double k0 = (ys[i] - vpY) / (H - vpY), k1 = (ys[i + 1] - vpY) / (H - vpY);
            for (int j = -14; j < 22; j++) {
                double xb0 = j * 48, xb1 = (j + 1) * 48;
                int[] px = {(int) (192 + (xb0 - 192) * k0), (int) (192 + (xb1 - 192) * k0),
                        (int) (192 + (xb1 - 192) * k1), (int) (192 + (xb0 - 192) * k1)};
                int[] py = {ys[i], ys[i], ys[i + 1], ys[i + 1]};
                g.setColor(shade(FLOOR[f - 1], r.nextInt(17) - 8 + i * 3));
                g.fillPolygon(px, py, 4);
                g.setColor(GROUT[f - 1]);
                g.drawPolygon(px, py, 4);
            }
        }
        g.setColor(new Color(0, 0, 0, 120));
        g.fillRect(0, WALL_BOTTOM, W, 3);
        g.setPaint(new GradientPaint(0, WALL_BOTTOM, new Color(0, 0, 0, 90), 0, H, new Color(0, 0, 0, 0)));
        g.fillRect(0, WALL_BOTTOM, W, H - WALL_BOTTOM);
        for (int i = 0; i < 70; i++) {
            g.setColor(new Color(0, 0, 0, 50));
            g.fillRect(r.nextInt(W), WALL_BOTTOM + 4 + r.nextInt(H - WALL_BOTTOM - 4), 1 + r.nextInt(3), 1);
        }

        /* piliers */
        for (int side = 0; side < 2; side++) {
            int x = side == 0 ? 0 : W - 18;
            g.setPaint(new GradientPaint(x, 0, shade(wall, -34), x + 18, 0, shade(wall, -62)));
            g.fillRect(x, 0, 18, WALL_BOTTOM + 3);
            g.setColor(shade(wall, 20));
            g.fillRect(side == 0 ? x + 14 : x, 0, 2, WALL_BOTTOM);
            g.setColor(shade(wall, -8));
            g.fillRect(x - (side == 0 ? 0 : 3), 0, 21, 7);
            g.fillRect(x - (side == 0 ? 0 : 3), WALL_BOTTOM - 6, 21, 8);
            g.setColor(new Color(0, 0, 0, 90));
            g.fillRect(side == 0 ? x + 18 : x - 4, 0, 4, WALL_BOTTOM);
        }

        /* supports de torches */
        for (int tx : new int[]{128, 256}) {
            g.setColor(rgb(70, 48, 34));
            g.fillRect(tx - 1, 62, 3, 12);
            g.setColor(rgb(40, 40, 52));
            g.fillRect(tx - 4, 58, 9, 4);
            g.fillRect(tx - 3, 62, 7, 1);
        }
        g.dispose();
        return img;
    }

    private void decorateWall(Graphics2D g, int f, Random r) {
        if (f == 1) {
            for (int bx : new int[]{66, 304}) {
                g.setColor(rgb(120, 28, 40));
                g.fillRect(bx, 10, 16, 36);
                for (int i = 0; i < 4; i++) {
                    g.setColor(i % 2 == 0 ? rgb(120, 28, 40) : new Color(0, 0, 0, 0));
                    g.fillRect(bx + i * 4, 46, 4, 5);
                }
                g.setColor(rgb(82, 18, 30));
                g.fillRect(bx, 10, 2, 36);
                g.setColor(GOLD);
                g.fillRect(bx + 6, 20, 4, 4);
                g.fillRect(bx + 4, 24, 8, 2);
                g.fillRect(bx + 7, 26, 2, 6);
            }
        } else if (f == 2) {
            for (int i = 0; i < 26; i++) {
                int x = r.nextInt(W), len = 6 + r.nextInt(26);
                g.setColor(rgb(56 + r.nextInt(30), 110 + r.nextInt(40), 70));
                g.fillRect(x, 0, 1 + r.nextInt(2), len);
            }
            for (int i = 0; i < 40; i++) {
                g.setColor(rgb(50 + r.nextInt(30), 100 + r.nextInt(40), 64));
                g.fillRect(r.nextInt(W), 70 + r.nextInt(34), 2 + r.nextInt(5), 1 + r.nextInt(2));
            }
        } else {
            for (int i = 0; i < 9; i++) {
                int x = 24 + r.nextInt(W - 48), y = 6 + r.nextInt(60);
                g.setColor(new Color(255, 70, 60, 200));
                for (int s = 0; s < 6; s++) {
                    int nx = x + r.nextInt(7) - 3, ny = y + 4 + r.nextInt(5);
                    g.drawLine(x, y, nx, ny);
                    x = nx;
                    y = ny;
                }
            }
            for (int cx : new int[]{70, 312}) {
                g.setColor(rgb(60, 60, 74));
                for (int y = 0; y < 56; y += 4) g.fillRect(cx + ((y / 4) % 2), y, 2 + ((y / 4 + 1) % 2), 3);
            }
        }
    }

    private void drawDoorway(Graphics2D g, int f, Random r) {
        Color frame = shade(WALL[f - 1], 24);
        g.setColor(frame);
        g.fillRect(154, 50, 76, WALL_BOTTOM - 50);
        g.fillArc(154, 14, 76, 76, 0, 180);
        g.setColor(shade(frame, -34));
        g.fillRect(158, 50, 68, WALL_BOTTOM - 50);
        g.fillArc(158, 18, 68, 68, 0, 180);
        g.setColor(rgb(8, 8, 14));
        g.fillRect(162, 52, 60, WALL_BOTTOM - 52);
        g.fillArc(162, 22, 60, 60, 0, 180);
        Color glow = f == 1 ? new Color(90, 100, 160, 90) : f == 2 ? new Color(60, 200, 170, 110) : new Color(255, 60, 50, 150);
        g.setPaint(new RadialGradientPaint(192, 86, 38, new float[]{0f, 1f}, new Color[]{glow, new Color(0, 0, 0, 0)}));
        g.fillRect(160, 20, 64, WALL_BOTTOM - 20);
        if (f == 1) {
            g.setColor(rgb(66, 70, 84));
            for (int x = 166; x <= 218; x += 7) g.fillRect(x, 26, 2, WALL_BOTTOM - 26);
            g.fillRect(162, 58, 60, 2);
        }
        for (int i = 0; i < 5; i++) {
            g.setColor(shade(frame, r.nextInt(30) - 15));
            g.fillRect(154 + i * 15 + r.nextInt(4), 48 + r.nextInt(3), 6, 2);
        }
    }

    /* ====================================================================
     *                            RENDU DU MONDE
     * ==================================================================== */

    private void renderWorld() {
        Graphics2D g = canvas.createGraphics();
        int fi = Math.max(0, Math.min(2, floorNo - 1));
        g.drawImage(backgrounds[fi], 0, 0, null);
        drawTorches(g, fi);

        shadow(g, HERO_X + (int) (165 * lunge(heroLungeT, HERO_LUNGE)), 18);
        boolean enemyShown = enemyVisible && (enemyAppear > 0 || enemyDying >= 0);
        if (enemyShown) shadow(g, ENEMY_X - (int) (enemyLungeDist() * lunge(enemyLungeT, ENEMY_LUNGE)), fi == 2 ? 26 : 20);

        boolean enemyFront = enemyLungeT >= 0;
        if (!enemyFront && enemyShown) drawEnemy(g);
        drawHero(g);
        if (enemyFront && enemyShown) drawEnemy(g);
        if (lootT >= 0) drawLoot(g);

        for (Slash s : slashes) drawSlash(g, s);
        drawParticles(g);
        g.dispose();
    }

    private void drawTorches(Graphics2D g, int fi) {
        Color tc = TORCH[fi];
        for (int tx : new int[]{128, 256}) {
            double flick = Math.sin(time * 13 + tx) * 0.5 + Math.sin(time * 7.3 + tx * 0.3) * 0.5;
            float rad = (float) (54 + flick * 5);
            g.setPaint(new RadialGradientPaint(tx, 56, rad, new float[]{0f, 1f},
                    new Color[]{new Color(tc.getRed(), tc.getGreen(), tc.getBlue(), 95), new Color(tc.getRed(), tc.getGreen(), tc.getBlue(), 0)}));
            g.fillRect(tx - 64, 0, 128, 130);
            int h = (int) (7 + flick * 2 + 2);
            g.setColor(shade(tc, -70));
            g.fillRect(tx - 3, 56 - h + 2, 7, h);
            g.setColor(tc);
            g.fillRect(tx - 2, 56 - h + 3, 5, h - 2);
            g.setColor(shade(tc, 90));
            g.fillRect(tx - 1, 56 - h / 2, 3, h / 2);
            g.setColor(rgb(255, 250, 220));
            g.fillRect(tx, 55 - h / 3, 1, h / 3);
        }
    }

    private void shadow(Graphics2D g, int x, int rx) {
        g.setColor(new Color(0, 0, 0, 90));
        g.fillOval(x - rx, GROUND - 3, rx * 2, 7);
    }

    private static double lunge(double t, double total) {
        if (t < 0) return 0;
        double u = t / total;
        if (u <= 0 || u >= 1) return 0;
        if (u < 0.4) {
            double k = u / 0.4;
            return k * k * (3 - 2 * k);
        }
        double k = (u - 0.4) / 0.6;
        return 1 - k * k * (3 - 2 * k);
    }

    private double enemyLungeDist() { return floorNo == 3 ? 150 : 165; }

    private void drawParticles(Graphics2D g) {
        Composite old = g.getComposite();
        for (Particle p : particles) {
            float a = (float) Math.max(0, Math.min(1, p.life / p.max * 1.6));
            g.setComposite(AlphaComposite.SrcOver.derive(a));
            g.setColor(p.color);
            g.fillRect((int) Math.round(p.x), (int) Math.round(p.y), p.size, p.size);
        }
        g.setComposite(old);
    }

    private void drawSlash(Graphics2D g, Slash s) {
        double u = 1 - s.life / s.max;
        Composite old = g.getComposite();
        Stroke os = g.getStroke();
        g.setComposite(AlphaComposite.SrcOver.derive((float) Math.max(0, 1 - u)));
        g.setStroke(new BasicStroke(3 - (float) u * 2));
        g.setColor(s.color);
        int r = (int) (14 + u * 12);
        g.drawArc((int) s.x - r, (int) s.y - r, r * 2, r * 2, (int) (130 - u * 40), 100);
        g.setStroke(os);
        g.setComposite(old);
    }

    /* ---------- outils de dessin ---------- */

    private Color tc(Color c) { return tintAmt <= 0 ? c : mix(c, tintColor, tintAmt); }

    private void px(Graphics2D g, Color c, int x, int y, int w, int h) {
        g.setColor(tc(c));
        g.fillRect(x, y, w, h);
    }

    private void line(Graphics2D g, Color c, double x0, double y0, double x1, double y1, int thick) {
        g.setColor(tc(c));
        int steps = (int) Math.max(1, Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        for (int i = 0; i <= steps; i++) {
            double k = i / (double) steps;
            g.fillRect((int) Math.round(x0 + (x1 - x0) * k - thick / 2.0), (int) Math.round(y0 + (y1 - y0) * k - thick / 2.0), thick, thick);
        }
    }

    private void alpha(Graphics2D g, double a) { g.setComposite(AlphaComposite.SrcOver.derive((float) Math.max(0, Math.min(1, a)))); }

    private static Color rgb(int r, int g, int b) { return new Color(clamp255(r), clamp255(g), clamp255(b)); }

    private static int clamp255(int v) { return Math.max(0, Math.min(255, v)); }

    private static Color shade(Color c, int d) { return rgb(c.getRed() + d, c.getGreen() + d, c.getBlue() + d); }

    private static Color mix(Color a, Color b, double t) {
        t = Math.max(0, Math.min(1, t));
        return rgb((int) (a.getRed() + (b.getRed() - a.getRed()) * t), (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private static double lerp(double a, double b, double t) { return a + (b - a) * t; }

    private static double ease(double k) {
        k = Math.max(0, Math.min(1, k));
        return k * k * (3 - 2 * k);
    }

    /* ====================================================================
     *                                HÉROS
     * ==================================================================== */

    private void drawHero(Graphics2D g0) {
        Graphics2D g = (Graphics2D) g0.create();
        boolean berserk = heroState.equals("BERSERKER");
        boolean defensive = heroState.equals("DÉFENSIF");
        boolean stunned = heroState.equals("ÉTOURDI");

        double lu = heroLungeT < 0 ? 0 : heroLungeT / HERO_LUNGE;
        double lp = lunge(heroLungeT, HERO_LUNGE);
        int cx = (int) Math.round(HERO_X + 165 * lp);
        int fy = GROUND;
        if (victory) fy -= (int) Math.round(Math.abs(Math.sin(time * 6)) * 5);

        if (heroDying) {
            double k = ease(heroDeadT / 0.8);
            g.rotate(Math.toRadians(-86 * k), cx, GROUND);
            alpha(g, 1 - Math.min(0.55, heroDeadT * 0.3));
        }

        tintAmt = heroFlash > 0 ? Math.min(1, heroFlash / 0.25) * 0.85 : 0;
        tintColor = Color.WHITE;

        int crouch = defensive ? 3 : stunned ? 2 : 0;
        int bob = (!stunned && !heroDying && Math.sin(time * 3) > 0) ? 1 : 0;
        int ty = fy - 20 + crouch - bob;

        /* auras derrière le héros */
        Composite base = g.getComposite();
        if (shownGear >= 3 && !heroDying) {
            double p = 0.5 + 0.5 * Math.sin(time * 3);
            alpha(g, 0.14 + 0.08 * p);
            g.setColor(rgb(220, 40, 110));
            g.fillOval(cx - 20, ty - 14, 40, 46);
            alpha(g, 0.18 + 0.08 * p);
            g.setColor(rgb(150, 30, 120));
            g.fillOval(cx - 14, ty - 8, 28, 36);
            g.setComposite(base);
        }
        if (berserk && !heroDying) {
            alpha(g, 0.20 + 0.10 * Math.sin(time * 14));
            g.setColor(rgb(255, 60, 40));
            g.fillOval(cx - 22, ty - 18, 44, 52);
            g.setComposite(base);
        }

        /* cape */
        Color capeA = rgb(160, 34, 52), capeB = rgb(112, 22, 40);
        double trail = 9 * lp;
        for (int i = 0; i < 13; i++) {
            double k = i / 12.0;
            int xl = (int) Math.round(cx - 6 - i * 0.35 - 2.2 * Math.sin(time * 5 - i * 0.5) * k - trail * k);
            px(g, i % 3 == 0 ? capeB : capeA, xl, ty + 1 + i - crouch / 2, cx - 5 - xl, 1);
        }

        /* jambes */
        int legH = 9 - crouch;
        int spread = (int) Math.round(3 * lp) + (defensive ? 1 : 0);
        Color legC = rgb(76, 86, 118), bootC = rgb(96, 62, 40);
        px(g, legC, cx - 6 - spread, fy - legH, 4, legH);
        px(g, legC, cx + 2 + spread, fy - legH, 4, legH);
        px(g, bootC, cx - 7 - spread, fy - 3, 5, 3);
        px(g, bootC, cx + 2 + spread, fy - 3, 6, 3);

        /* torse */
        Color steel = rgb(152, 170, 198), steelD = rgb(106, 122, 152), steelL = rgb(204, 218, 238);
        px(g, steel, cx - 6, ty, 12, 11);
        px(g, steelD, cx + 3, ty, 3, 11);
        px(g, steelL, cx - 6, ty, 1, 10);
        px(g, rgb(232, 186, 72), cx - 6, ty + 8, 12, 2);
        px(g, rgb(196, 42, 62), cx - 2, ty + 2, 4, 4);
        px(g, GOLD, cx - 1, ty + 3, 2, 2);
        px(g, steelL, cx - 9, ty - 1, 5, 3);
        px(g, steel, cx + 3, ty - 1, 5, 3);

        /* tête */
        int hx = cx - 5, hy = ty - 10 + (stunned ? 1 : 0);
        Color skin = berserk ? rgb(226, 120, 96) : rgb(238, 194, 154);
        px(g, steel, hx, hy, 10, 5);
        px(g, steelL, hx + 1, hy, 8, 1);
        px(g, steelD, hx, hy + 4, 10, 1);
        px(g, steel, hx, hy + 5, 3, 5);
        px(g, skin, hx + 3, hy + 5, 7, 5);
        px(g, rgb(40, 36, 52), hx + 3, hy + 5, 7, 1);
        px(g, berserk ? rgb(255, 60, 40) : WHITE, hx + 7, hy + 6, 2, 2);
        px(g, berserk ? rgb(120, 10, 10) : rgb(30, 34, 50), hx + 8, hy + 6, 1, 2);
        px(g, rgb(120, 60, 50), hx + 6, hy + 9, berserk ? 3 : 2, 1);
        px(g, rgb(196, 42, 62), hx + 1, hy - 3, 6, 3);
        for (int i = 0; i < 4; i++)
            px(g, i % 2 == 0 ? rgb(160, 34, 52) : rgb(120, 24, 40), hx - 1 - i, hy - 2 + (int) Math.round(1.5 * Math.sin(time * 6 - i)) + i / 2, 2, 2);

        /* bouclier Titan */
        if (shownGear >= 2) drawShield(g, defensive ? cx + 9 : cx - 1, ty + 1);

        /* bras + épée */
        double windup = lu <= 0 ? 0 : lu < 0.15 ? lu / 0.15 : lu < 0.4 ? 1 - (lu - 0.15) / 0.25 : 0;
        int shX = cx + 4, shY = ty + 3;
        int handX = cx + 10 + (int) Math.round(3 * lp), handY = ty + 6 - (int) Math.round(4 * windup);
        double ang;
        if (heroDying) ang = 70;
        else if (victory) { ang = -88; handY = ty - 1; handX = cx + 8; }
        else if (stunned) ang = 78 + 4 * Math.sin(time * 3);
        else if (defensive) { ang = -32; handX = cx + 11; }
        else if (heroLungeT >= 0) {
            if (lu < 0.15) ang = lerp(-62, -135, lu / 0.15);
            else if (lu < 0.4) ang = lerp(-135, 28, ease((lu - 0.15) / 0.25));
            else ang = lerp(28, -62, ease((lu - 0.4) / 0.6));
        } else ang = (berserk ? -52 : -62) + 3 * Math.sin(time * (berserk ? 9 : 2.5));

        line(g, steelD, shX, shY, handX, handY, 3);
        px(g, rgb(150, 100, 56), handX - 1, handY - 1, 3, 3);
        drawSword(g, handX, handY, ang);

        /* effets de posture */
        if (defensive) {
            Stroke os = g.getStroke();
            double pulse = 0.5 + 0.5 * Math.sin(time * 8);
            alpha(g, 0.16 + 0.06 * pulse);
            g.setColor(rgb(120, 195, 255));
            g.fillOval(cx - 17, ty - 18, 42, 52);
            alpha(g, 0.75);
            g.setStroke(new BasicStroke(2));
            g.drawOval(cx - 17, ty - 18, 42, 52);
            alpha(g, 0.5 + 0.4 * pulse);
            g.setColor(WHITE);
            g.drawArc(cx - 13, ty - 14, 34, 44, 100, 50);
            g.setStroke(os);
            g.setComposite(base);
        }
        if (stunned && !heroDying) {
            for (int i = 0; i < 3; i++) {
                double a = time * 4 + i * 2.094;
                int sx = cx + (int) Math.round(9 * Math.cos(a)), sy = hy - 4 + (int) Math.round(3 * Math.sin(a));
                px(g, rgb(255, 226, 90), sx, sy - 1, 1, 3);
                px(g, rgb(255, 226, 90), sx - 1, sy, 3, 1);
            }
        }
        tintAmt = 0;
        g.dispose();
    }

    private void drawSword(Graphics2D g, int hx, int hy, double angDeg) {
        double rad = Math.toRadians(angDeg), dx = Math.cos(rad), dy = Math.sin(rad);
        boolean flame = shownGear >= 1;
        int len = 17;
        double gx = hx + dx * 2, gy = hy + dy * 2;
        double bx0 = hx + dx * 3, by0 = hy + dy * 3, bx1 = hx + dx * (3 + len), by1 = hy + dy * (3 + len);

        if (flame && !heroDying) {
            Composite old = g.getComposite();
            alpha(g, 0.28 + 0.08 * Math.sin(time * 12));
            g.setColor(rgb(255, 140, 40));
            int mx = (int) ((bx0 + bx1) / 2), my = (int) ((by0 + by1) / 2);
            g.fillOval(mx - 12, my - 12, 24, 24);
            g.setComposite(old);
        }
        line(g, flame ? rgb(228, 78, 30) : rgb(138, 150, 176), bx0, by0, bx1, by1, 3);
        line(g, flame ? rgb(255, 206, 90) : rgb(226, 234, 248), bx0, by0, bx1, by1, 1);
        px(g, flame ? rgb(255, 240, 190) : WHITE, (int) bx1, (int) by1, 1, 1);
        line(g, rgb(232, 186, 72), gx - dy * 3, gy + dx * 3, gx + dy * 3, gy - dx * 3, 2);
        px(g, rgb(232, 186, 72), (int) Math.round(hx - dx * 2), (int) Math.round(hy - dy * 2), 2, 2);
        heroTipX = bx1;
        heroTipY = by1;
    }

    private void drawShield(Graphics2D g, int sx, int sy) {
        int[] widths = {11, 11, 11, 11, 10, 10, 9, 8, 7, 5, 3};
        Color rim = rgb(240, 196, 84), body = rgb(52, 94, 176), hi = rgb(96, 142, 222);
        for (int r = 0; r < widths.length; r++) {
            int w = widths[r], x0 = sx - w / 2;
            px(g, body, x0, sy + r, w, 1);
            px(g, hi, x0 + 1, sy + r, 2, 1);
            px(g, rim, x0, sy + r, 1, 1);
            px(g, rim, x0 + w - 1, sy + r, 1, 1);
        }
        px(g, rim, sx - 5, sy, 11, 1);
        px(g, rim, sx - 1, sy + widths.length, 3, 1);
        px(g, rgb(255, 236, 172), sx, sy + 2, 1, 7);
        px(g, rgb(255, 236, 172), sx - 2, sy + 4, 5, 1);
    }

    /* ====================================================================
     *                               ENNEMIS
     * ==================================================================== */

    private void drawEnemy(Graphics2D g0) {
        Graphics2D g = (Graphics2D) g0.create();
        double lp = lunge(enemyLungeT, ENEMY_LUNGE);
        int cx = ENEMY_X - (int) Math.round(enemyLungeDist() * lp);
        int fy = GROUND;
        double alpha = 1;

        if (enemyDying >= 0) {
            alpha = Math.max(0, 1 - enemyDying / 1.0);
            cx += (int) Math.round(Math.sin(time * 60) * 1.5);
            if (alpha <= 0) { g.dispose(); return; }
            tintAmt = Math.max(0, 0.9 - enemyDying * 1.5);
        } else {
            tintAmt = enemyFlash > 0 ? Math.min(1, enemyFlash / 0.22) * 0.85 : 0;
            if (enemyAppear < 1) {
                double k = ease(enemyAppear);
                fy -= (int) Math.round((1 - k) * (1 - k) * 90);
                alpha = Math.min(1, enemyAppear * 2.5);
            }
        }
        tintColor = Color.WHITE;
        alpha(g, alpha);
        if (floorNo == 1) drawGhoul(g, cx, fy, lp);
        else if (floorNo == 2) drawGolem(g, cx, fy, lp);
        else drawTitan(g, cx, fy, lp);
        tintAmt = 0;
        g.dispose();
    }

    /** Étage 1 : fantôme vert flottant. */
    private void drawGhoul(Graphics2D g, int cx, int fy, double lp) {
        int hover = (int) Math.round(5 + 3 * Math.sin(time * 2.2));
        int top = fy - hover - 36;
        for (int r = 0; r < 28; r++) {
            int w = r < 9 ? (int) (8 + r * 1.4) : 21;
            Color c = mix(rgb(150, 246, 182), rgb(66, 164, 128), r / 28.0);
            px(g, c, cx - w / 2, top + r, w, 1);
            px(g, shade(c, -46), cx - w / 2, top + r, 1, 1);
            px(g, shade(c, -46), cx + w / 2 - 1, top + r, 1, 1);
        }
        for (int i = 0; i < 5; i++) {
            int len = 5 + (int) Math.round(3 + 3 * Math.sin(time * 3 + i * 1.3));
            Color c = mix(rgb(66, 164, 128), rgb(40, 110, 100), i % 2);
            px(g, c, cx - 10 + i * 4, top + 28, 4, len);
        }
        px(g, rgb(190, 255, 214), cx - 5, top + 3, 5, 2);
        /* yeux creux */
        px(g, rgb(12, 24, 28), cx - 9, top + 9, 5, 7);
        px(g, rgb(12, 24, 28), cx - 1, top + 9, 5, 7);
        double glow = 0.5 + 0.5 * Math.sin(time * 5);
        Color eye = mix(rgb(120, 255, 180), WHITE, glow);
        px(g, eye, cx - 8, top + 11, 2, 2);
        px(g, eye, cx, top + 11, 2, 2);
        /* bouche */
        px(g, rgb(12, 24, 28), cx - 9, top + 19, 12, 4);
        for (int i = 0; i < 4; i++) px(g, rgb(214, 255, 230), cx - 8 + i * 3, top + 19, 1, 2);
        /* bras */
        double reach = lp * 6;
        line(g, rgb(96, 206, 156), cx - 10, top + 14, cx - 18 - reach, top + 26 - reach * 0.5, 3);
        px(g, rgb(214, 255, 230), (int) (cx - 21 - reach), (int) (top + 26 - reach * 0.5), 3, 1);
        px(g, rgb(214, 255, 230), (int) (cx - 21 - reach), (int) (top + 28 - reach * 0.5), 3, 1);
        line(g, rgb(76, 176, 140), cx + 9, top + 14, cx + 14, top + 28, 3);
    }

    /** Étage 2 : golem de pierre avec une pile de blocs qui vacille. */
    private void drawGolem(Graphics2D g, int cx, int fy, double lp) {
        Color stone = rgb(134, 130, 146), dark = rgb(88, 84, 102), light = rgb(176, 172, 188), moss = rgb(80, 142, 72);
        int breathe = (int) Math.round(Math.sin(time * 1.8));
        /* jambes */
        px(g, stone, cx - 12, fy - 12, 10, 12);
        px(g, stone, cx + 2, fy - 12, 10, 12);
        px(g, dark, cx - 12, fy - 3, 10, 3);
        px(g, dark, cx + 2, fy - 3, 10, 3);
        px(g, light, cx - 12, fy - 12, 10, 1);
        px(g, light, cx + 2, fy - 12, 10, 1);
        /* bras */
        int armLift = (int) Math.round(10 * lp);
        px(g, stone, cx - 26, fy - 32 - armLift, 10, 18);
        px(g, dark, cx - 26, fy - 18 - armLift, 10, 5);
        px(g, light, cx - 26, fy - 32 - armLift, 10, 1);
        px(g, stone, cx + 16, fy - 32, 10, 18);
        px(g, dark, cx + 16, fy - 18, 10, 5);
        px(g, light, cx + 16, fy - 32, 10, 1);
        /* torse en strates */
        int ty = fy - 31 + breathe;
        for (int r = 0; r < 19; r++) {
            Color c = shade(stone, (r / 6) % 2 == 0 ? 0 : -12);
            px(g, c, cx - 15, ty + r, 30, 1);
        }
        for (int b = 0; b < 3; b++) px(g, shade(dark, -8), cx - 15, ty + 6 * b + 5, 30, 1);
        px(g, light, cx - 15, ty, 30, 1);
        px(g, dark, cx + 10, ty, 5, 19);
        px(g, moss, cx - 13, ty + 1, 7, 2);
        px(g, moss, cx - 15, ty + 3, 3, 4);
        px(g, moss, cx + 4, ty + 11, 6, 2);
        /* fissures de lave */
        double lava = 0.6 + 0.4 * Math.sin(time * 3);
        Color lc = mix(rgb(190, 60, 20), rgb(255, 190, 80), lava);
        line(g, lc, cx - 4, ty + 4, cx - 1, ty + 9, 1);
        line(g, lc, cx - 1, ty + 9, cx - 5, ty + 14, 1);
        line(g, lc, cx + 4, ty + 6, cx + 7, ty + 12, 1);
        /* tête */
        int hy = ty - 11;
        px(g, stone, cx - 8, hy, 16, 11);
        px(g, light, cx - 8, hy, 16, 1);
        px(g, dark, cx + 4, hy, 4, 11);
        px(g, rgb(20, 16, 24), cx - 6, hy + 4, 4, 3);
        px(g, rgb(20, 16, 24), cx + 0, hy + 4, 4, 3);
        Color eye = mix(rgb(255, 150, 40), rgb(255, 226, 120), lava);
        px(g, eye, cx - 5, hy + 5, 2, 2);
        px(g, eye, cx + 1, hy + 5, 2, 2);
        px(g, rgb(20, 16, 24), cx - 5, hy + 9, 9, 1);
        /* pile de blocs qui vacille ("stack overflow") */
        int sway = (int) Math.round(Math.sin(time * 2.6) * 2);
        px(g, shade(stone, 6), cx - 6 + sway / 2, hy - 5, 12, 5);
        px(g, shade(stone, -6), cx - 5 + sway, hy - 10, 10, 5);
        px(g, rgb(190, 100, 50), cx - 4 + sway + sway / 2, hy - 15, 8, 5);
        px(g, rgb(255, 190, 90), cx - 4 + sway + sway / 2, hy - 15, 8, 1);
    }

    /** Étage 3 : titan cuirassé avec un cadenas géant. */
    private void drawTitan(Graphics2D g, int cx, int fy, double lp) {
        Color arm = rgb(88, 62, 134), armD = rgb(56, 38, 94), armL = rgb(132, 98, 186);
        int breathe = (int) Math.round(Math.sin(time * 1.5));
        /* aura sombre */
        Composite base = g.getComposite();
        alpha(g, 0.22 + 0.08 * Math.sin(time * 2));
        g.setColor(rgb(120, 40, 170));
        g.fillOval(cx - 34, fy - 76, 68, 80);
        g.setComposite(base);
        /* jambes */
        px(g, armD, cx - 18, fy - 18, 13, 18);
        px(g, armD, cx + 5, fy - 18, 13, 18);
        px(g, arm, cx - 18, fy - 18, 13, 3);
        px(g, arm, cx + 5, fy - 18, 13, 3);
        px(g, rgb(34, 24, 56), cx - 20, fy - 5, 16, 5);
        px(g, rgb(34, 24, 56), cx + 4, fy - 5, 16, 5);
        /* bras et chaînes */
        int lift = (int) Math.round(12 * lp);
        px(g, arm, cx - 34, fy - 48 - lift, 12, 28);
        px(g, armD, cx - 34, fy - 26 - lift, 12, 6);
        px(g, arm, cx + 22, fy - 48, 12, 28);
        px(g, armD, cx + 22, fy - 26, 12, 6);
        for (int i = 0; i < 6; i++) {
            int sw = (int) Math.round(Math.sin(time * 2 + i * 0.6) * (1 + i * 0.4));
            px(g, i % 2 == 0 ? rgb(150, 150, 168) : rgb(104, 104, 124), cx + 26 + sw, fy - 20 + i * 3, 3, 3);
        }
        /* torse */
        int ty = fy - 44 + breathe;
        px(g, arm, cx - 21, ty, 42, 28);
        px(g, armD, cx + 11, ty, 10, 28);
        px(g, armL, cx - 21, ty, 42, 2);
        px(g, armL, cx - 21, ty, 2, 28);
        for (int i = 0; i < 3; i++) px(g, armD, cx - 21, ty + 8 + i * 7, 42, 1);
        px(g, rgb(34, 24, 56), cx - 21, ty + 24, 42, 4);
        /* cadenas doré */
        double shine = 0.5 + 0.5 * Math.sin(time * 2.5);
        px(g, rgb(150, 110, 40), cx - 5, ty + 5, 10, 3);
        px(g, rgb(150, 110, 40), cx - 5, ty + 5, 2, 8);
        px(g, rgb(150, 110, 40), cx + 3, ty + 5, 2, 8);
        px(g, mix(rgb(226, 176, 60), rgb(255, 236, 150), shine), cx - 7, ty + 12, 14, 11);
        px(g, rgb(178, 128, 40), cx - 7, ty + 20, 14, 3);
        px(g, rgb(30, 22, 12), cx - 1, ty + 15, 2, 4);
        px(g, rgb(30, 22, 12), cx - 2, ty + 14, 4, 2);
        /* épaulières à pointes */
        for (int s = 0; s < 2; s++) {
            int sx = s == 0 ? cx - 30 : cx + 14;
            int dy = s == 0 ? -lift : 0;
            px(g, armL, sx, ty - 4 + dy, 16, 8);
            px(g, armD, sx, ty + 2 + dy, 16, 2);
            for (int k = 0; k < 4; k++) px(g, rgb(214, 208, 230), sx + 2 + k * 4, ty - 8 + dy + k % 2, 2, 4 - k % 2);
        }
        /* tête casquée + cornes */
        int hy = ty - 15;
        px(g, arm, cx - 9, hy, 18, 15);
        px(g, armL, cx - 9, hy, 18, 2);
        px(g, armD, cx + 3, hy, 6, 15);
        for (int k = 0; k < 7; k++) {
            px(g, rgb(224, 218, 236), cx - 11 - k / 2, hy - 1 - k, 3, 2);
            px(g, rgb(224, 218, 236), cx + 9 + k / 2, hy - 1 - k, 3, 2);
        }
        px(g, rgb(14, 8, 20), cx - 7, hy + 5, 14, 4);
        double eyeP = 0.6 + 0.4 * Math.sin(time * 4);
        Color eye = mix(rgb(220, 30, 40), rgb(255, 130, 110), eyeP);
        px(g, eye, cx - 6, hy + 6, 4, 2);
        px(g, eye, cx + 0, hy + 6, 4, 2);
        for (int k = 0; k < 5; k++) px(g, rgb(14, 8, 20), cx - 6 + k * 3, hy + 10, 1, 4);
    }

    /* ---------- butin ---------- */

    private void drawLoot(Graphics2D g0) {
        Graphics2D g = (Graphics2D) g0.create();
        double k = ease(lootT / 0.8);
        double x = lerp(ENEMY_X, HERO_X, k), y = lerp(enemyCenterY(), GROUND - 22, k) - Math.sin(k * Math.PI) * 26;
        int ix = (int) x, iy = (int) y;
        Color glow = lootItem == Item.SWORD ? rgb(255, 170, 60) : lootItem == Item.SHIELD ? rgb(110, 170, 255) : rgb(230, 60, 120);
        alpha(g, 0.3);
        g.setColor(glow);
        g.fillOval(ix - 12, iy - 12, 24, 24);
        alpha(g, 1);
        if (lootItem == Item.SWORD) {
            line(g, rgb(255, 150, 50), ix - 6, iy + 6, ix + 6, iy - 6, 3);
            line(g, rgb(255, 224, 140), ix - 6, iy + 6, ix + 6, iy - 6, 1);
            line(g, GOLD, ix - 5, iy - 3, ix - 1, iy + 1, 2);
        } else if (lootItem == Item.SHIELD) {
            drawShieldIcon(g, ix, iy - 5);
        } else {
            px(g, rgb(230, 60, 120), ix - 4, iy - 4, 8, 8);
            px(g, rgb(255, 170, 200), ix - 2, iy - 2, 3, 3);
        }
        g.dispose();
    }

    private void drawShieldIcon(Graphics2D g, int sx, int sy) {
        int[] widths = {9, 9, 9, 8, 7, 5, 3};
        for (int r = 0; r < widths.length; r++) {
            px(g, rgb(52, 94, 176), sx - widths[r] / 2, sy + r, widths[r], 1);
            px(g, rgb(240, 196, 84), sx - widths[r] / 2, sy + r, 1, 1);
            px(g, rgb(240, 196, 84), sx + widths[r] / 2, sy + r, 1, 1);
        }
        px(g, rgb(240, 196, 84), sx - 4, sy, 9, 1);
    }

    /* ====================================================================
     *                        AFFICHAGE (agrandi + HUD)
     * ==================================================================== */

    @Override
    protected void paintComponent(Graphics g0) {
        super.paintComponent(g0);
        Graphics2D g = (Graphics2D) g0.create();
        renderWorld();

        int pw = getWidth(), ph = getHeight();
        scale = Math.min(pw / (double) W, ph / (double) H);
        drawW = (int) (W * scale);
        drawH = (int) (H * scale);
        originX = (pw - drawW) / 2;
        originY = (ph - drawH) / 2;

        g.setColor(BG);
        g.fillRect(0, 0, pw, ph);
        int sx = shake > 0 ? (int) Math.round((rng.nextDouble() - 0.5) * 2 * shake * scale * 0.5) : 0;
        int sy = shake > 0 ? (int) Math.round((rng.nextDouble() - 0.5) * 2 * shake * scale * 0.5) : 0;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.setClip(originX, originY, drawW, drawH);
        g.drawImage(canvas, originX + sx, originY + sy, drawW, drawH, null);

        float rad = (float) (Math.max(drawW, drawH) * 0.72);
        g.setPaint(new RadialGradientPaint(originX + drawW / 2f, originY + drawH / 2f, rad, new float[]{0.55f, 1f},
                new Color[]{new Color(0, 0, 0, 0), new Color(0, 0, 0, 170)}));
        g.fillRect(originX, originY, drawW, drawH);

        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        drawFloatTexts(g);
        drawHud(g);
        drawBanner(g);
        if (fade > 0) {
            g.setColor(new Color(0, 0, 0, (int) (255 * Math.min(1, fade))));
            g.fillRect(originX, originY, drawW, drawH);
        }
        drawEndOverlay(g);
        g.dispose();
    }

    private double u() { return Math.max(0.7, Math.min(1.5, drawW / 990.0)); }

    private void drawFloatTexts(Graphics2D g) {
        double u = u();
        for (FloatText t : texts) {
            float a = (float) Math.max(0, Math.min(1, t.life / t.max * 2));
            Font f = new Font("SansSerif", Font.BOLD, (int) (t.size * u));
            int x = (int) (originX + t.x * scale), y = (int) (originY + t.y * scale);
            textCentered(g, t.text, x, y, f, new Color(t.color.getRed(), t.color.getGreen(), t.color.getBlue(), (int) (255 * a)), a);
        }
    }

    private void textCentered(Graphics2D g, String s, int cx, int baseline, Font f, Color c, double alpha) {
        g.setFont(f);
        int w = g.getFontMetrics().stringWidth(s);
        g.setColor(new Color(0, 0, 0, (int) (200 * alpha)));
        g.drawString(s, cx - w / 2 + 2, baseline + 2);
        g.setColor(c);
        g.drawString(s, cx - w / 2, baseline);
    }

    private void textAt(Graphics2D g, String s, int x, int baseline, Font f, Color c) {
        g.setFont(f);
        g.setColor(new Color(0, 0, 0, 170));
        g.drawString(s, x + 1, baseline + 1);
        g.setColor(c);
        g.drawString(s, x, baseline);
    }

    private void textRight(Graphics2D g, String s, int xr, int baseline, Font f, Color c) {
        g.setFont(f);
        textAt(g, s, xr - g.getFontMetrics().stringWidth(s), baseline, f, c);
    }

    private void plate(Graphics2D g, double x, double y, double w, double h) {
        RoundRectangle2D r = new RoundRectangle2D.Double(x, y, w, h, 14, 14);
        g.setColor(new Color(10, 14, 26, 205));
        g.fill(r);
        g.setColor(new Color(100, 116, 150, 200));
        g.setStroke(new BasicStroke(1.5f));
        g.draw(r);
    }

    private void bar(Graphics2D g, double x, double y, double w, double h, double ratio, double ghost, Color fill, String label, double u) {
        g.setColor(new Color(34, 42, 58));
        g.fill(new RoundRectangle2D.Double(x, y, w, h, h, h));
        g.setColor(new Color(240, 205, 110, 200));
        g.fill(new RoundRectangle2D.Double(x, y, Math.max(h, w * Math.max(0, Math.min(1, ghost))), h, h, h));
        if (ratio > 0) {
            g.setColor(fill);
            g.fill(new RoundRectangle2D.Double(x, y, Math.max(h * 0.8, w * Math.max(0, Math.min(1, ratio))), h, h, h));
            g.setColor(new Color(255, 255, 255, 55));
            g.fill(new RoundRectangle2D.Double(x + 2, y + 2, Math.max(h * 0.6, w * ratio - 4), h * 0.35, h, h));
        }
        g.setColor(new Color(90, 104, 134));
        g.setStroke(new BasicStroke(1f));
        g.draw(new RoundRectangle2D.Double(x, y, w, h, h, h));
        Font f = new Font("SansSerif", Font.BOLD, (int) (12 * u));
        g.setFont(f);
        int tw = g.getFontMetrics().stringWidth(label);
        textAt(g, label, (int) (x + (w - tw) / 2), (int) (y + h * 0.5 + g.getFontMetrics().getAscent() * 0.36), f, WHITE);
    }

    private void drawHud(Graphics2D g) {
        double u = u();
        double pad = 14 * u, pw = 300 * u;

        /* --- plaque héros --- */
        double hx = originX + pad, hy = originY + pad * 0.9, hh = 108 * u;
        plate(g, hx, hy, pw, hh);
        textAt(g, "ARTHUR", (int) (hx + 14 * u), (int) (hy + 24 * u), new Font("SansSerif", Font.BOLD, (int) (17 * u)), GOLD);
        textRight(g, "HÉROS", (int) (hx + pw - 14 * u), (int) (hy + 22 * u), new Font("SansSerif", Font.BOLD, (int) (11 * u)), rgb(140, 156, 190));
        double ratio = shownHeroHp / 100.0;
        Color hpC = ratio > 0.5 ? rgb(78, 202, 148) : ratio > 0.3 ? rgb(236, 190, 80) : rgb(232, 88, 100);
        bar(g, hx + 12 * u, hy + 32 * u, pw - 24 * u, 18 * u, ratio, ghostHero / 100.0, hpC, shownHeroHp + " / 100 PV", u);

        Color chip = heroState.equals("BERSERKER") ? rgb(214, 70, 60) : heroState.equals("DÉFENSIF") ? rgb(70, 140, 220)
                : heroState.equals("ÉTOURDI") ? rgb(214, 180, 50) : rgb(96, 112, 146);
        double cy = hy + 58 * u, cw = 104 * u, ch = 20 * u;
        g.setColor(chip);
        g.fill(new RoundRectangle2D.Double(hx + 12 * u, cy, cw, ch, ch, ch));
        Font chipF = new Font("SansSerif", Font.BOLD, (int) (11 * u));
        g.setFont(chipF);
        String chipText = heroState;
        textCentered(g, chipText, (int) (hx + 12 * u + cw / 2), (int) (cy + ch * 0.68), chipF, heroState.equals("ÉTOURDI") ? rgb(40, 30, 6) : WHITE, 0.0);
        int atkShown = heroState.equals("BERSERKER") ? shownAtk * 2 : shownAtk;
        int defShown = heroState.equals("BERSERKER") ? 0 : shownDef;
        Font stF = new Font("SansSerif", Font.BOLD, (int) (13 * u));
        textAt(g, "ATK " + atkShown, (int) (hx + 128 * u), (int) (cy + ch * 0.72), stF, rgb(255, 184, 100));
        textAt(g, "DEF " + defShown, (int) (hx + 200 * u), (int) (cy + ch * 0.72), stF, rgb(140, 200, 255));

        String[] labels = {"Épée", "Bouclier", "Aura"};
        Item[] items = Item.values();
        for (int i = 0; i < 3; i++) {
            double ix = hx + 14 * u + i * 94 * u, iy = hy + 84 * u;
            boolean lit = shownGear > i;
            drawIcon(g, items[i], ix, iy, 16 * u, lit);
            textAt(g, labels[i], (int) (ix + 22 * u), (int) (iy + 12 * u), new Font("SansSerif", Font.BOLD, (int) (11 * u)),
                    lit ? WHITE : rgb(88, 100, 124));
        }

        /* --- plaque ennemi --- */
        double ex = originX + drawW - pad - pw, eh = 72 * u;
        plate(g, ex, hy, pw, eh);
        textAt(g, enemyName.toUpperCase(), (int) (ex + 14 * u), (int) (hy + 24 * u), new Font("SansSerif", Font.BOLD, (int) (14 * u)), rgb(255, 130, 140));
        double er = enemyMax == 0 ? 0 : shownEnemyHp / (double) enemyMax;
        bar(g, ex + 12 * u, hy + 36 * u, pw - 24 * u, 18 * u, er, ghostEnemy / Math.max(1, enemyMax), rgb(227, 95, 112),
                shownEnemyHp + " / " + enemyMax + " PV", u);

        /* --- centre : étage et score --- */
        int mid = originX + drawW / 2;
        textCentered(g, "DUNGEON PATTERNS", mid, (int) (hy + 16 * u), new Font("SansSerif", Font.BOLD, (int) (11 * u)), rgb(150, 160, 190), 0.8);
        textCentered(g, "ÉTAGE " + floorNo + " / 3", mid, (int) (hy + 42 * u), new Font("SansSerif", Font.BOLD, (int) (22 * u)), GOLD, 1);
        textCentered(g, "SCORE  " + shownScore, mid, (int) (hy + 64 * u), new Font("SansSerif", Font.BOLD, (int) (14 * u)), WHITE, 1);
        for (int i = 0; i < 3; i++) {
            g.setColor(i < floorNo ? GOLD : rgb(60, 70, 92));
            g.fillRect((int) (mid - 22 * u + i * 16 * u), (int) (hy + 72 * u), (int) (12 * u), (int) (5 * u));
        }
    }

    private void drawIcon(Graphics2D g, Item it, double x, double y, double s, boolean lit) {
        Color off = rgb(66, 76, 98);
        Stroke os = g.getStroke();
        g.setStroke(new BasicStroke((float) (s * 0.2), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        if (it == Item.SWORD) {
            g.setColor(lit ? rgb(255, 170, 60) : off);
            g.drawLine((int) (x + s * 0.15), (int) (y + s * 0.85), (int) (x + s * 0.85), (int) (y + s * 0.15));
            g.setColor(lit ? GOLD : off);
            g.drawLine((int) (x + s * 0.25), (int) (y + s * 0.45), (int) (x + s * 0.55), (int) (y + s * 0.75));
        } else if (it == Item.SHIELD) {
            Path2D p = new Path2D.Double();
            p.moveTo(x + s * 0.1, y + s * 0.1);
            p.lineTo(x + s * 0.9, y + s * 0.1);
            p.lineTo(x + s * 0.9, y + s * 0.5);
            p.quadTo(x + s * 0.9, y + s * 0.85, x + s * 0.5, y + s);
            p.quadTo(x + s * 0.1, y + s * 0.85, x + s * 0.1, y + s * 0.5);
            p.closePath();
            g.setColor(lit ? rgb(60, 104, 190) : rgb(44, 52, 70));
            g.fill(p);
            g.setColor(lit ? rgb(240, 196, 84) : off);
            g.setStroke(new BasicStroke(1.6f));
            g.draw(p);
        } else {
            g.setColor(lit ? rgb(230, 64, 124) : off);
            g.drawOval((int) (x + s * 0.1), (int) (y + s * 0.1), (int) (s * 0.8), (int) (s * 0.8));
            g.setColor(lit ? rgb(255, 170, 200) : off);
            g.fillOval((int) (x + s * 0.38), (int) (y + s * 0.38), (int) (s * 0.24), (int) (s * 0.24));
        }
        g.setStroke(os);
    }

    private void drawBanner(Graphics2D g) {
        if (bannerT >= bannerDur) return;
        double k = bannerT < 0.25 ? bannerT / 0.25 : bannerT > bannerDur - 0.5 ? (bannerDur - bannerT) / 0.5 : 1;
        k = Math.max(0, Math.min(1, k));
        double u = u();
        int mid = originX + drawW / 2, y = originY + (int) (drawH * 0.30);
        g.setColor(new Color(0, 0, 0, (int) (130 * k)));
        g.fillRect(originX, y - (int) (44 * u), drawW, (int) (84 * u));
        Color c = new Color(bannerColor.getRed(), bannerColor.getGreen(), bannerColor.getBlue(), (int) (255 * k));
        textCentered(g, bannerTitle, mid, y, new Font("SansSerif", Font.BOLD, (int) (34 * u)), c, k);
        textCentered(g, bannerSub, mid, y + (int) (28 * u), new Font("SansSerif", Font.BOLD, (int) (18 * u)),
                new Color(238, 242, 250, (int) (255 * k)), k);
    }

    private void drawEndOverlay(Graphics2D g) {
        if (ended == 0) return;
        double k = Math.max(0, Math.min(1, (endT - 0.7) / 0.6));
        if (k <= 0) return;
        double u = u();
        g.setColor(new Color(0, 0, 0, (int) (150 * k)));
        g.fillRect(originX, originY, drawW, drawH);
        int mid = originX + drawW / 2, y = originY + (int) (drawH * 0.50);
        boolean win = ended == 1;
        Color c = win ? GOLD : rgb(236, 84, 96);
        textCentered(g, win ? "VICTOIRE !" : "DÉFAITE", mid, y, new Font("SansSerif", Font.BOLD, (int) (58 * u)),
                new Color(c.getRed(), c.getGreen(), c.getBlue(), (int) (255 * k)), k);
        textCentered(g, "Score final : " + shownScore, mid, y + (int) (38 * u), new Font("SansSerif", Font.BOLD, (int) (22 * u)),
                new Color(238, 242, 250, (int) (255 * k)), k);
        textCentered(g, win ? "La Tour des Anomalies est purgée. Objektia est sauvée."
                        : "Les anomalies ont gagné cette fois...",
                mid, y + (int) (66 * u), new Font("SansSerif", Font.PLAIN, (int) (15 * u)), new Color(178, 191, 213, (int) (255 * k)), k);
        textCentered(g, "Appuyez sur REJOUER (Entrée)", mid, y + (int) (96 * u), new Font("SansSerif", Font.BOLD, (int) (14 * u)),
                new Color(241, 190, 91, (int) (255 * k)), k);
    }
}
