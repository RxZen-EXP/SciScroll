# Journaux d'actions SciFlash

Chaque fichier `log_N.txt` est une copie du journal d'une session de l'application.

- Une action par ligne, avec la date et l'heure : `2026-12-10 14:22:33.412 | CLIC | button #btn-next · Suivant`.
- Le journal repart à zéro à chaque lancement de l'application.
- Le bouton **Réglages → Journal des actions → Envoyer les logs sur GitHub** crée le fichier suivant dans ce dossier.
- `log_1.txt` est la première copie, `log_2.txt` la deuxième, et ainsi de suite.

Types de lignes :

| Type | Sens |
| --- | --- |
| `APP` | Lancement : version, appareil, écran, voix disponible |
| `CLIC` | Appui de l'utilisateur sur un bouton, un lien, un onglet |
| `CLIC AUTO` | Appui déclenché par le code, sans l'utilisateur |
| `SAISIE` | Champ ou liste modifié (les clés et jetons sont masqués) |
| `TOUCHE` | Touche Entrée ou Échap |
| `AUTO` | Action automatique : mise à jour, carte affichée, moteur Kokoro |
| `RESEAU` | Appel réseau : adresse sans paramètres, code, durée |
| `ERREUR` | Erreur JavaScript, promesse rejetée, échec du moteur |

Aucune clé API et aucun jeton GitHub n'est écrit dans ces fichiers.
