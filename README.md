# Citizen Stats (citizenstats) — NeoForge 21.1.215 / MC 1.21.1 / Java 21

Statistiques des joueurs et de la fréquentation du serveur **Citizen**, consultables sur un tableau de bord web médiéval.

Mod **serveur uniquement** : à déposer dans le dossier `mods` du serveur, rien à installer chez les joueurs (compatible PC et console via Citizen Bedrock).
Il ne fait que lire et enregistrer des statistiques : aucune administration, aucune sanction, aucune modification de la whitelist.

## Installation
1. Récupérer `citizenstats-x.y.z.jar` dans les *Releases* du dépôt (compilé par GitHub Actions).
2. Le copier par FTP dans `mods/` du serveur, puis redémarrer.
3. Ouvrir le port **30014** (déjà prévu) : le site est sur http://mc312.boxtoplay.com:30014
4. Au premier démarrage, `config/citizenstats.json` est créé avec un **mot de passe staff** aléatoire (`staff_password`).

## Commandes
| Commande | Rôle |
|---|---|
| `/stats` | résumé dans le chat + lien **privé** vers « Mon registre » |
| `/stats joueur <pseudo>` | statistiques publiques d'un joueur + lien |
| `/stats serveur` | statistiques globales |
| `/stats classement` | classements |
| `/stats semaine` · `/stats mois` · `/stats année` | rapports |
| `/stats calendrier` · `/stats heures` | calendrier de fréquentation, heures de pointe |
| `/stats nouveaulien` | remplace son lien personnel (l'ancien ne marche plus) |
| `/stats admin` | lien staff à usage unique (10 min) — staff |
| `/stats reload` | recharge la configuration — staff |

Staff = permission vanilla niveau 2 (OP) **ou** admin de Citizen Admin s'il est installé.

## Le site (port 30014)
- **Le royaume** : joueurs enregistrés, connectés, actifs 7/30 jours, record simultané, temps de jeu cumulé, connexions, morts, kills, monstres, boss, blocs minés/posés, distance, les joueurs les plus actifs / les plus de temps de jeu / de kills / de boss / de blocs minés.
- **Classements** : top 10 actifs, temps de jeu, PvP, monstres, boss, minage, constructions, distance, temps de jeu du mois (mois au choix) et de la semaine.
- **Calendrier** : couleurs selon le nombre de joueurs uniques, distinction « en ligne sans joueur » (gris) / « serveur hors ligne » (gris hachuré), clic sur un jour pour le détail, navigation mois et années.
- **Journée / Semaine / Mois / Année** : joueurs uniques, connexions, heures jouées, moyennes, records, heures de pointe, top 10 et flop 10 des journées, journées calmes, vides et hors ligne, jour de la semaine le plus/moins fréquenté, joueur le plus actif, nouveaux joueurs, retours après une longue absence, évolution par rapport à la période précédente.
- **Comparer** deux mois avec les variations en %. Sans données, aucune valeur n'est inventée (« pas de données »).
- **Heures de pointe** par jour, semaine ou mois (graphiques sur 24 h).
- **Joueurs** : profil public (combat, construction et récolte, exploration).
- **Mon registre** (lien privé de `/stats`) : ses propres connexions, absences, historique des sessions, temps par dimension.
- **Staff** (mot de passe ou `/stats admin`) :
  - **À contacter** : joueurs whitelistés absents depuis 7 jours ou plus (`contact_after_days`), y compris ceux qui n'ont jamais rejoint, avec leur compte Discord (profil, mention et message prêt à copier) et un bouton « contacté » (effacé automatiquement quand le joueur revient). Rien n'est envoyé automatiquement. Un joueur avec un ticket d'absence ouvert n'est plus proposé à contacter : il apparaît dans « Tickets ouverts » jusqu'à la fermeture du ticket.
  - **Factions** : une liste par groupe avec, pour chaque membre, le grade, le compte Discord, le statut, la dernière connexion, les jours d'absence, les jours joués sur 7 et 30 jours, le temps de jeu ; filtre « inactifs seulement » et accès à la fiche complète du joueur.
    - **Dragonniers, Chasseurs de dragon** (et toute autre faction de Citizen Factions) : membres et grades repris **automatiquement** depuis `world/citizenfactions/factions.json` (lecture seule).
    - **Pyromancie, Luminomancie, Hématomancie** (`manual_groups`) : le responsable ajoute les joueurs avec leur **pseudo Discord** (ou mention, identifiant, voire pseudo Minecraft) ; les comptes Minecraft liés (PC et console) sont retrouvés via la whitelist Discord et `/pseudo`.
    - Les pseudos Discord viennent de la liste des membres du serveur Discord, lue toutes les 30 minutes avec le bot déjà configuré dans Citizen Discord (aucun réglage supplémentaire, rien n'est modifié sur Discord).
  - **Bouton « Absence »** (joueurs inactifs, dans « À contacter », « Factions » et « Toutes les absences ») : ouvre sur Discord un ticket privé dans la catégorie « Absences non justifiées » (créée au besoin) avec le joueur mentionné et un message lui demandant de justifier son absence. Le ticket est un salon privé entre le joueur et le staff (administrateurs du Discord). Le panel affiche ensuite « Ticket ouvert » (lien direct) et un bouton « Fermer » qui supprime le salon. Aucun rôle n'est utilisé, créé ni modifié. Le bot de Citizen Discord doit avoir la permission « Gérer les salons ».
  - **Absences justifiées (grade Discord « Absent »)** :
    - le staff clique sur « 🕊 Justifiée » (date de retour et motif facultatifs) : le grade **Absent** est donné au joueur sur Discord ; un grade donné à la main sur Discord est aussi repris (lecture des membres toutes les 5 minutes) ;
    - le joueur disparaît de « À contacter » et apparaît avec la mention « Absent justifié » (aussi dans Factions et Toutes les absences) ;
    - au bout de `absence_check_days` jours (14 par défaut) ou une fois la date de retour passée, le panel affiche « À vérifier » : bouton « Vérifié » (nouvelle date de retour possible) ou « Retirer » ;
    - le salon **#je-ne-suis-plus-absent** (créé automatiquement, visible seulement par le grade Absent) contient un message avec ✅ : quand le joueur clique, son grade Absent est retiré dans les 30 secondes ;
    - tant qu'il a le grade, le joueur ne peut pas se connecter au serveur Minecraft : un message lui demande d'aller dans ce salon (`absent_blocks_login`).
    - Seul le grade « Absent » est créé, donné ou retiré : aucun autre rôle n'est touché. Le bot de Citizen Discord doit avoir la permission « Gérer les rôles », et son propre rôle doit être au-dessus du grade Absent.
  - **Toutes les absences** : statut de chaque joueur (actif / peu actif / absent depuis plusieurs jours / inactif / jamais connecté), fiche complète avec l'historique des sessions, présents de chaque journée.

Seuls les joueurs **actuellement whitelistés et toujours membres du serveur Discord** apparaissent dans les listes (classements, recherche, absences, contacts) : un joueur retiré de la whitelist disparaît du site, ses données restent conservées et reviennent s'il est de nouveau autorisé. Les totaux historiques du serveur (morts, blocs, fréquentation) gardent tout le monde. Les joueurs dont le compte Discord a quitté le serveur Discord sont repérés à chaque lecture des membres (toutes les 5 minutes) : ils sont retirés des listes, leur absence justifiée est effacée, et ils sont regroupés dans « Ont quitté le Discord » (onglet Toutes les absences). Ils réapparaissent s'ils reviennent. Si l'option « Server Members Intent » du bot est désactivée, Discord refuse la liste complète : le mod vérifie alors chaque compte lié un par un (même résultat, un peu plus lent). L'activer sur le portail développeur Discord (Bot → Privileged Gateway Intents) donne la liste complète.

Whitelist suivie : celle de **Citizen Discord** (`config/citizendiscord/whitelist.json`) si le mod est installé et sa whitelist active, sinon la whitelist Minecraft ; les OP restent autorisés. Le compte Discord d'un joueur vient de la whitelist Discord et des liens `/pseudo`. Tout est lu, jamais modifié.

Les données privées (connexions, absences, sessions) ne sont jamais montrées aux autres joueurs.

## D'où viennent les chiffres
- **Statistiques Minecraft** (`world/stats/<uuid>.json`) : temps de jeu total, morts, kills, monstres, dégâts, blocs minés/posés, objets, distances, sauts. Elles couvrent tout l'historique, y compris avant le mod, et sont relues toutes les 5 minutes (à chaque sauvegarde du monde).
- **Suivi Citizen Stats** (depuis l'installation) : connexions/déconnexions, sessions, temps de jeu par jour/mois/dimension, présence du serveur minute par minute, joueurs simultanés, boss vaincus (tag `c:bosses` + `extra_bosses`).
- **Blocs posés** = objets-blocs « utilisés » dans les statistiques Minecraft.
- **Victoires en combat** = joueurs vaincus + boss vaincus.

## Reconnexion, whitelist et crash
- Chaque joueur est identifié par son **UUID** : il retrouve son profil à chaque connexion, sans doublon.
- Au démarrage, la whitelist est **lue** (jamais modifiée) : chaque joueur autorisé reçoit son profil sans avoir à se reconnecter. Les anciens joueurs ayant déjà des statistiques Minecraft sont aussi retrouvés (pseudos via `usercache.json`).
- La whitelist est surveillée en continu : un joueur ajouté pendant que le serveur tourne (à la main ou par Citizen Discord) apparaît dans la minute.
- Pour les joueurs connus avant l'installation, les dates sont retrouvées dans les fichiers de Minecraft : **dernière connexion** = date d'enregistrement de `playerdata/<uuid>.dat` (écrit à chaque déconnexion), **première trace** = plus ancien progrès horodaté (`advancements/<uuid>.json`). Elles sont signalées comme « retrouvées » sur le site. Le détail jour par jour avant l'installation n'existe pas et n'est pas inventé.
- Un battement est écrit chaque minute : après un crash, les sessions ouvertes sont fermées à l'heure du dernier battement.

## Données (dans le monde : `world/citizenstats/`)
- `players.json`, `server.json`, `days/AAAA.json` (une archive par année), `sessions/AAAA-MM.jsonl` (historique des connexions, un fichier par mois).
- Sauvegarde toutes les 5 minutes hors du thread principal, et à l'arrêt. Chaque fichier garde une copie `.bak`.
- Les historiques de sessions de plus de `session_history_months` mois sont supprimés ; le détail journalier par joueur est gardé `player_daily_retention_days` jours (les totaux mensuels sont gardés).

## Configuration (`config/citizenstats.json`)
| Clé | Défaut | Rôle |
|---|---|---|
| `port` / `bind_address` | 30014 / 0.0.0.0 | port du site (changement au redémarrage) |
| `public_url` | http://mc312.boxtoplay.com:30014 | adresse utilisée dans les liens du chat |
| `staff_password` | aléatoire | mot de passe de l'espace staff |
| `server_stats_access` | public | `public`, `joueurs` (lien /stats requis) ou `staff` |
| `leaderboards_access` | public | idem pour classements et profils publics |
| `staff_permission_level` | 2 | niveau OP donnant l'accès staff |
| `return_after_days` | 14 | « revenu après une longue absence » |
| `active_max_days_since_last`, `active_min_days_in_week` | 2, 3 | joueur actif |
| `low_activity_max_days` | 7 | peu actif |
| `absent_max_days` | 30 | absent depuis plusieurs jours (au-delà : inactif) |
| `monthly_active_min_days` | 4 | « joueur actif » dans un rapport mensuel |
| `contact_after_days` | 7 | absence à partir de laquelle un joueur est proposé « à contacter » |
| `contact_message` | message type | message proposé au staff (`{pseudo}`, `{jours}`) |
| `absence_category` | Absences non justifiées | catégorie Discord des tickets d'absence |
| `absence_message` | message type | message du ticket (`{mention}`, `{pseudo}`, `{jours}`, `{derniere}`) |
| `absent_role_name` | Absent | grade Discord des absences justifiées |
| `absent_return_channel` | je-ne-suis-plus-absent | salon où le joueur signale son retour |
| `absence_check_days` | 14 | délai avant de demander de vérifier la date de retour |
| `absent_blocks_login` | true | empêche la connexion des joueurs ayant le grade Absent |
| `manual_groups` | Pyromancie, Luminomancie, Hématomancie | groupes remplis à la main dans l'onglet Factions |
| `calendar_levels` | [1, 3, 6, 10] | seuils de couleur du calendrier |
| `low_day_max_players` | 2 | « journée avec peu de connexions » |
| `extra_bosses` | [] | entités comptées comme boss, ex. `"iceandfire:fire_dragon"` |

## Intégrations Citizen (facultatives)
Aucun autre mod n'est requis. Citizen Admin est reconnu pour l'accès staff s'il est installé.
Les autres mods peuvent ajouter des lignes au profil public d'un joueur :

```java
if (ModList.get().isLoaded("citizenstats")) {
    fr.citizen.stats.api.CitizenStatsApi.registerProfileSection("Guilde",
        uuid -> Map.of("Guilde", guildName(uuid)));
}
```
`CitizenStatsApi` donne aussi `totalPlayTimeMs(uuid)`, `activityStatus(uuid)` et `lastSeen(uuid)`.

## Compilation
Pousser sur `main` : GitHub Actions compile (`gradle build`) et publie le .jar en Release.
