# Dungeon Patterns — L'Éveil du Héros

Projet Java Swing avec les patrons **Singleton**, **State** et **Decorator**.

## Lancer

Prérequis : JDK 17 ou plus récent.

```bash
cd src
javac -encoding UTF-8 *.java
java Main
```

Sous Windows PowerShell, exécuter les mêmes commandes depuis le dossier `src`.

## Contenu
- `GameEngine` : Singleton et progression sur 3 étages.
- `HeroState` : Normal, Berserker, Défensif et Étourdi.
- `HeroDecorator` : Épée enflammée, Bouclier Titan et Aura vampirique.
- `GameEngine` émet des événements visuels (`Fx`) pour chaque coup, soin, changement d'état, butin...
- `BattleScene` : **scène de jeu 2D** (Java2D, rendu pixel-art) : donjon différent à chaque étage, héros et
  3 ennemis animés, équipement visible sur le héros (décorateurs), posture visible (états), particules,
  dégâts flottants, tremblement d'écran, butin, bannières d'étage, écrans de victoire/défaite.
- `GameWindow` : fenêtre avec la scène, 4 actions, bouton Rejouer et journal de combat.

## Contrôles
`1` / Espace : attaquer — `2` : défensif — `3` : berserk — `4` : fiche — `Entrée` : rejouer (fin de partie).

Le jeu affiche aussi les événements dans la console.
