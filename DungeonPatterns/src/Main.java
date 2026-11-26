import javax.swing.*;
import java.util.*;
import java.util.function.Consumer;

public class Main {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
            } catch (Exception ignored) {
                // look & feel par défaut
            }
            GameEngine.getInstance().start();
            new GameWindow(GameEngine.getInstance()).setVisible(true);
        });
    }
}

/* ===================== DECORATOR ===================== */

interface Character {
    int getAttackPower();
    int getDefenseValue();
    String getDescription();
}

class BasicHero implements Character {
    private final String name;
    private final int attack, defense;

    BasicHero(String n, int a, int d) { name = n; attack = a; defense = d; }

    public int getAttackPower() { return attack; }
    public int getDefenseValue() { return defense; }
    public String getDescription() { return "Épée d'entraînement"; }
    String getName() { return name; }
}

abstract class HeroDecorator implements Character {
    protected final Character wrapped;

    HeroDecorator(Character c) { wrapped = c; }

    public int getAttackPower() { return wrapped.getAttackPower(); }
    public int getDefenseValue() { return wrapped.getDefenseValue(); }
    public String getDescription() { return wrapped.getDescription(); }
}

class FlameSwordDecorator extends HeroDecorator {
    FlameSwordDecorator(Character c) { super(c); }
    public int getAttackPower() { return super.getAttackPower() + 15; }
    public String getDescription() { return super.getDescription() + " • Épée enflammée (+15 ATK)"; }
}

class TitanShieldDecorator extends HeroDecorator {
    TitanShieldDecorator(Character c) { super(c); }
    public int getDefenseValue() { return super.getDefenseValue() + 20; }
    public String getDescription() { return super.getDescription() + " • Bouclier Titan (+20 DEF)"; }
}

class VampiricAuraDecorator extends HeroDecorator {
    VampiricAuraDecorator(Character c) { super(c); }
    public String getDescription() { return super.getDescription() + " • Aura vampirique (20% vol de vie)"; }
}

/* ======================== STATE ======================== */

interface HeroState {
    int attack(Hero h, Enemy e);
    void defend(Hero h);
    void takeDamage(Hero h, int amount);
    String name();
}

class NormalState implements HeroState {
    public int attack(Hero h, Enemy e) { return h.strike(e, 1); }
    public void defend(Hero h) {
        h.setState(new DefensiveState());
        h.heal(5);
        h.log("Garde activée : +5 PV et réduction des dégâts de 75%.");
    }
    public void takeDamage(Hero h, int n) {
        h.receive(Math.max(0, n - h.defense()));
        h.checkBerserk();
    }
    public String name() { return "NORMAL"; }
}

class BerserkerState implements HeroState {
    public int attack(Hero h, Enemy e) { return h.strike(e, 2); }
    public void defend(Hero h) {
        h.setState(new DefensiveState());
        h.heal(5);
        h.log("La rage cède la place à la garde (+5 PV).");
    }
    public void takeDamage(Hero h, int n) { h.receive(n); }
    public String name() { return "BERSERKER"; }
}

class DefensiveState implements HeroState {
    public int attack(Hero h, Enemy e) {
        h.setState(new NormalState());
        return h.strike(e, 1);
    }
    public void defend(Hero h) {
        h.heal(5);
        h.log("Garde maintenue : +5 PV.");
    }
    public void takeDamage(Hero h, int n) {
        h.receive(Math.max(0, (int) Math.ceil(Math.max(0, n - h.defense()) * 0.25)));
        h.setState(new NormalState());
        h.checkBerserk();
    }
    public String name() { return "DÉFENSIF"; }
}

class StunnedState implements HeroState {
    public int attack(Hero h, Enemy e) {
        h.log("Étourdi ! Le héros perd son tour.");
        h.setState(new NormalState());
        return 0;
    }
    public void defend(Hero h) {
        h.log("Étourdi ! Le héros perd son tour.");
        h.setState(new NormalState());
    }
    public void takeDamage(Hero h, int n) { h.receive(Math.max(0, n - h.defense())); }
    public String name() { return "ÉTOURDI"; }
}

/* ======================== MODÈLE ======================== */

class Hero {
    private final String name;
    private int hp = 100;
    private Character gear;
    private int gearLevel = 0;
    private HeroState state = new NormalState();
    private final GameEngine engine;

    Hero(String name, GameEngine engine) {
        this.name = name;
        this.engine = engine;
        gear = new BasicHero(name, 20, 10);
    }

    int attack(Enemy e) { return state.attack(this, e); }
    void defend() { state.defend(this); }
    void takeDamage(int n) { state.takeDamage(this, n); }

    int strike(Enemy e, int multiplier) {
        int damage = gear.getAttackPower() * multiplier;
        e.hit(damage);
        engine.fx("STRIKE", damage, e.hp, multiplier, "");
        log("⚔ " + name + " inflige " + damage + " dégâts" + (multiplier == 2 ? " en rage !" : "."));
        if (hasAura()) {
            int heal = (int) Math.floor(Math.min(damage, damage + e.hp) * .2);
            heal(heal, true);
            log("✦ Aura vampirique : +" + heal + " PV.");
        }
        return damage;
    }

    boolean hasAura() { return gear instanceof VampiricAuraDecorator; }

    void heal(int n) { heal(n, false); }

    void heal(int n, boolean drain) {
        int before = hp;
        hp = Math.min(100, hp + n);
        engine.fx("HEAL", hp - before, hp, drain ? 1 : 0, "");
    }

    void receive(int n) {
        hp = Math.max(0, hp - n);
        engine.fx("HURT", n, hp, 0, "");
        log("✹ " + name + " subit " + n + " dégâts.");
    }

    void checkBerserk() {
        if (hp > 0 && hp <= 30 && !(state instanceof BerserkerState)) {
            setState(new BerserkerState());
            log("🔥 PV ≤ 30% : BERSERKER automatique !");
        }
    }

    void setState(HeroState s) {
        state = s;
        engine.fx("STATE", 0, 0, 0, s.name());
    }

    void rage() {
        setState(new BerserkerState());
        log("🔥 Rage activée : attaque x2, défense 0.");
    }

    void stun() {
        setState(new StunnedState());
        log("⚡ Coup critique : héros étourdi !");
    }

    void equip(int floor) {
        String item = "";
        if (floor == 1) { gear = new FlameSwordDecorator(gear); item = "Épée enflammée"; }
        if (floor == 2) { gear = new TitanShieldDecorator(gear); item = "Bouclier Titan"; }
        if (floor == 3) { gear = new VampiricAuraDecorator(gear); item = "Aura vampirique"; }
        gearLevel++;
        engine.fx("EQUIP", gear.getAttackPower(), gear.getDefenseValue(), floor, item);
        log("🎁 Nouveau butin : " + gear.getDescription());
    }

    int defense() { return gear.getDefenseValue(); }
    int hp() { return hp; }
    String stateName() { return state.name(); }
    String equipment() { return gear.getDescription(); }
    int atk() { return gear.getAttackPower(); }
    int def() { return gear.getDefenseValue(); }
    int gearLevel() { return gearLevel; }
    String name() { return name; }
    void log(String s) { engine.log(s); }
}

class Enemy {
    final String name;
    final int maxHp, damage;
    int hp;
    final int criticalChance;

    Enemy(String n, int hp, int dmg, int crit) {
        name = n;
        maxHp = hp;
        this.hp = hp;
        damage = dmg;
        criticalChance = crit;
    }

    void hit(int amount) { hp = Math.max(0, hp - amount); }
}

/**
 * Événement visuel émis par le moteur : la scène 2D les rejoue dans l'ordre
 * (type = STRIKE, HURT, HEAL, STATE, ENEMY_ATTACK, ENEMY_DEAD, EQUIP, SPAWN,
 * VICTORY, DEFEAT, LOG).
 */
record Fx(String type, int a, int b, int c, String s) { }

/* ======================= SINGLETON ======================= */

class GameEngine {
    private static final GameEngine INSTANCE = new GameEngine();

    private GameEngine() { }

    static GameEngine getInstance() { return INSTANCE; }

    private final java.util.List<String> logs = new ArrayList<>();
    private final java.util.List<Runnable> listeners = new ArrayList<>();
    private final java.util.List<Consumer<Fx>> fxListeners = new ArrayList<>();
    private final Random random = new Random();
    private Hero hero;
    private Enemy enemy;
    private int floor, score;
    private boolean finished;

    void start() {
        logs.clear();
        hero = new Hero("Arthur", this);
        floor = 1;
        score = 0;
        finished = false;
        spawn();
        log("Bienvenue dans la Tour des Anomalies !");
    }

    void spawn() {
        if (floor == 1) enemy = new Enemy("NullPointer Ghoul", 60, 24, 10);
        else if (floor == 2) enemy = new Enemy("StackOverflow Golem", 100, 30, 15);
        else enemy = new Enemy("Deadlock Titan", 140, 36, 20);
        fx("SPAWN", floor, enemy.maxHp, 0, enemy.name);
        log("ÉTAGE " + floor + "/3 — " + enemy.name + " apparaît !");
    }

    void action(int choice) {
        if (finished) return;
        if (choice == 4) {
            log("FICHE — ATK " + hero.atk() + " | DEF " + hero.def() + " | " + hero.equipment());
            notifyListeners();
            return;
        }
        boolean stunned = hero.stateName().equals("ÉTOURDI");
        if (choice == 1) hero.attack(enemy);
        else if (choice == 2) hero.defend();
        else if (choice == 3) {
            if (stunned) hero.defend();
            else hero.rage();
        } else return;

        if (enemy.hp == 0) {
            fx("ENEMY_DEAD", floor * 100, 0, floor, enemy.name);
            score += floor * 100;
            log("🏆 " + enemy.name + " vaincu ! +" + (floor * 100) + " points.");
            hero.equip(floor);
            if (floor == 3) {
                finished = true;
                log("VICTOIRE ! Score final : " + score);
                fx("VICTORY", score, 0, 0, "");
            } else {
                floor++;
                spawn();
            }
            notifyListeners();
            return;
        }

        int incoming = enemy.damage + random.nextInt(7);
        boolean crit = random.nextInt(100) < enemy.criticalChance;
        fx("ENEMY_ATTACK", incoming, crit ? 1 : 0, floor, enemy.name);
        hero.takeDamage(incoming);
        if (hero.hp() == 0) {
            finished = true;
            log("DÉFAITE — Score : " + score);
            fx("DEFEAT", score, 0, 0, "");
        } else if (crit && !stunned) {
            hero.stun();
        }
        notifyListeners();
    }

    void log(String s) {
        logs.add(s);
        System.out.println(s);
        fx("LOG", 0, 0, 0, s);
        notifyListeners();
    }

    void fx(String type, int a, int b, int c, String s) {
        Fx event = new Fx(type, a, b, c, s);
        for (Consumer<Fx> l : new ArrayList<>(fxListeners)) l.accept(event);
    }

    void addFxListener(Consumer<Fx> l) { fxListeners.add(l); }
    void addListener(Runnable r) { listeners.add(r); }

    private void notifyListeners() {
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }

    Hero hero() { return hero; }
    Enemy enemy() { return enemy; }
    int floor() { return floor; }
    int score() { return score; }
    boolean finished() { return finished; }
    java.util.List<String> logs() { return logs; }
}
