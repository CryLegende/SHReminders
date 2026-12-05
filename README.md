<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHReminders

*Rappels programmés par joueur (ex. prochain vote), même hors ligne, avec placeholder du temps restant.*

<img src="https://img.shields.io/badge/Paper-26.3-f2a900?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Rappels programmés par joueur (ex. prochain vote), même hors ligne, avec placeholder du temps restant.

Utilisé sur : **Opale**.

Un rappel se programme pour un joueur avec un délai, par la console (votes du site, menus des kits). À l'échéance, sa commande console est lancée, joueur connecté ou non (un message privé Discord, par exemple), et le joueur présent voit un titre, un message, une barre d'action et entend un son. Le rappel peut ensuite se répéter : une répétition n'a lieu que joueur connecté, et celle qui tombe pendant son absence part à sa connexion.

Les rappels en attente sont dans une table MariaDB. Le planificateur ne regarde chaque seconde que les rappels dus (file triée par heure), et le placeholder d'un joueur ne lit que ses rappels : le coût ne dépend pas du nombre de rappels en attente.

## Dépendances

- Base MariaDB (section `base-de-donnees`)
- Optionnelles : `PlaceholderAPI` (placeholders), `SHNetwork` (plusieurs serveurs sur les mêmes rappels)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shreminders schedule <joueur> <id>` | `/shreminders <joueur> <id>` | Programme un rappel pour un joueur, même hors ligne ; celui du même identifiant déjà programmé pour lui est remplacé. Depuis la console, seules les erreurs répondent. | `shreminders.admin.schedule` |
| `/shreminders list [joueur]` | — | Rappels en attente : le nombre par identifiant, ou ceux d'un joueur avec le temps restant. | `shreminders.admin.list` |
| `/shreminders notifications <joueur> [<groupe> <activer\|desactiver>]` | — | Groupes de rappels coupés par un joueur ; avec un groupe, les coupe ou les rétablit pour lui. | `shreminders.admin.notifications` |
| `/shreminders reload` | — | Relit `config.yml` et `messages.yml`. Un fichier illisible annule le rechargement et le fichier fautif est indiqué. Les rappels en attente dont l'identifiant a disparu de `config.yml` sont supprimés (en réseau : ignorés par ce serveur). | `shreminders.admin.reload` |
| `/shreminders import` | — | Reprend dans la base les rappels d'un fichier `reminders.yml` du dossier du plugin (fait seul au démarrage). | `shreminders.admin.import` |

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shreminders.admin` | Toute l'administration (parent des cinq permissions suivantes). | `op` |
| `shreminders.admin.schedule` | Programmer un rappel pour un joueur. | `op` |
| `shreminders.admin.list` | Consulter les rappels en attente. | `op` |
| `shreminders.admin.notifications` | Voir et changer les groupes de rappels coupés par un joueur. | `op` |
| `shreminders.admin.reload` | Recharger `config.yml` et `messages.yml`. | `op` |
| `shreminders.admin.import` | Reprendre dans la base les rappels d'un fichier `reminders.yml`. | `op` |

## Placeholders

| Placeholder | Rend |
|---|---|
| `%shreminders_next_<nom>%` | Temps restant avant le rappel du joueur dont la clé `placeholder` vaut `<nom>` (sinon son identifiant en minuscules sans signes), au format des unités `countdown_*` de `messages.yml` (`2h 5min 3s`). Sans rappel en attente : un texte de `placeholder-textes`. |
| `%shreminders_notifications_<groupe>%` | `placeholder_notifications_on` ou `placeholder_notifications_off` de `messages.yml`. |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHReminders/
├── <a href="src/main/resources/config.yml">config.yml</a>
└── <a href="src/main/resources/messages.yml">messages.yml</a>
</pre>

`config.yml` décrit chaque option en tête de fichier. Les tables sont décrites dans <a href="sql/schema.sql">sql/schema.sql</a> ; le plugin les crée si elles manquent.

## Rappels coupés par les joueurs

Un rappel peut porter un `groupe` (par exemple `vote` sur tous les rappels de vote). Un joueur qui a coupé un groupe ne voit plus en jeu les rappels de ce groupe : ni titre, ni message, ni barre d'action, ni son. La commande console du rappel est lancée quand même : un message privé Discord, par exemple, garde son propre réglage.

- **Données.** Table `base-de-donnees.table-coupes` : une ligne `(uuid, reminder_group, player_name)` par joueur et par groupe coupé.
- **Qui écrit.** `/shreminders notifications`, ou tout autre outil qui a les droits sur la table (le site, par exemple). Le plugin relit la table entière toutes les `preferences.relecture-secondes` et ne consulte qu'une copie en mémoire ; une base injoignable garde la dernière copie.

## Plusieurs serveurs (SHNetwork)

Quand `SHNetwork` est installé et que `reseau.actif` vaut `true`, les serveurs qui partagent la même base partagent les mêmes rappels.

- **Une seule exécution.** Il n'y a pas de serveur meneur : chaque serveur réclame en base les rappels échus. Le rappel principal se réclame par un `UPDATE` (ou un `DELETE` sans répétition) dont la condition reprend l'état lu : pas encore passé et à cette heure. Le serveur qui touche la ligne lance la commande console ; les autres voient zéro ligne et relisent. Un serveur qui tombe ne retarde rien, et la même commande n'est jamais lancée deux fois. Si le serveur qui a réclamé s'arrête avant de lancer la commande, elle est perdue plutôt que rejouée.
- **Affichage.** Le serveur qui a réclamé montre le rappel à son joueur s'il est chez lui et publie `fire` sur le canal `reseau.canal` ; le serveur où se trouve le joueur le lui montre.
- **Répétitions.** Seul le serveur où se trouve le joueur les réclame. Le compteur et l'heure suivante sont dans la ligne : un joueur qui change de serveur ne voit ni répétition en double ni répétition perdue.
- **Programmation.** Le joueur est retrouvé parmi les joueurs connectés au réseau, puis dans la table `reseau.table-comptes`, puis parmi ceux déjà venus sur ce serveur. L'UUID est celui du réseau, jamais celui d'une recherche Mojang.
- **Rappel absent de `config.yml`.** Un serveur qui ne connaît pas un identifiant l'ignore (avertissement dans la console) sans supprimer sa ligne. Tous les serveurs doivent avoir les mêmes rappels et des horloges synchronisées.
- **Mode réseau inutilisable.** Si SHNetwork est présent mais ne répond pas, le plugin se désactive au démarrage plutôt que de laisser chaque serveur lancer les commandes de ses propres rappels.

## Base injoignable

Au démarrage, le plugin réessaie toutes les 10 secondes ; en attendant, rien n'est déclenché et `/shreminders schedule` répond que les rappels ne sont pas chargés. Un rappel échu dont la réclamation échoue est retenté 10 secondes plus tard.

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
