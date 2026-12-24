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
- Optionnelles : `PlaceholderAPI` (placeholders)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shreminders schedule <joueur> <id>` | `/shreminders <joueur> <id>` | Programme un rappel pour un joueur, même hors ligne ; celui du même identifiant déjà programmé pour lui est remplacé. Depuis la console, seules les erreurs répondent. | `shreminders.admin.schedule` |
| `/shreminders list [joueur]` | — | Rappels en attente : le nombre par identifiant, ou ceux d'un joueur avec le temps restant. | `shreminders.admin.list` |
| `/shreminders notifications <joueur> [<groupe> <activer\|desactiver>]` | — | Groupes de rappels coupés par un joueur ; avec un groupe, les coupe ou les rétablit pour lui. | `shreminders.admin.notifications` |
| `/shreminders reload` | — | Relit `config.yml` et `messages.yml`. Un fichier illisible annule le rechargement et le fichier fautif est indiqué. Les rappels en attente dont l'identifiant a disparu de `config.yml` sont supprimés. | `shreminders.admin.reload` |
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
| `%shreminders_absence%` | Les rappels de kit (section `absence` : commande de clic et nombre de jours) tombés pendant que le joueur était absent, en une ligne, dite une fois ; vide sinon. Le rappel est gardé en base jusque-là, et reprendre le kit l'efface. |
| `%shreminders_notifications_<groupe>%` | `placeholder_notifications_on` ou `placeholder_notifications_off` de `messages.yml`. |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHReminders/
├── <a href="src/main/resources/config.yml">config.yml</a>
└── <a href="src/main/resources/messages.yml">messages.yml</a>
</pre>

`config.yml` décrit chaque option en tête de fichier. Les tables sont décrites dans <a href="sql/schema.sql">sql/schema.sql</a> ; le plugin les crée si elles manquent.

## Clic et rappels réunis

Le message d'un rappel s'ouvre d'un clic (`clic:` par rappel : `/vote`, `/kits`). Deux rappels d'un même groupe tombés
à moins de `regroupement.fenetre-minutes` l'un de l'autre n'en font qu'un (texte de `regroupement.groupes.<groupe>`,
avec `%count%`) : un seul titre, un seul message, un seul son. Les commandes console partent toujours une par rappel.

## Rappels coupés par les joueurs

Un rappel peut porter un `groupe` (par exemple `vote` sur tous les rappels de vote). Un joueur qui a coupé un groupe ne voit plus en jeu les rappels de ce groupe : ni titre, ni message, ni barre d'action, ni son. La commande console du rappel est lancée quand même : un message privé Discord, par exemple, garde son propre réglage.

- **Données.** Table `base-de-donnees.table-coupes` : une ligne `(uuid, reminder_group, player_name)` par joueur et par groupe coupé.
- **Qui écrit.** `/shreminders notifications`, ou tout autre outil qui a les droits sur la table (le site, par exemple). Le plugin relit la table entière toutes les `preferences.relecture-secondes` et ne consulte qu'une copie en mémoire ; une base injoignable garde la dernière copie.

## Base injoignable

Au démarrage, le plugin réessaie toutes les 10 secondes ; en attendant, rien n'est déclenché, `/shreminders schedule` répond que les rappels ne sont pas chargés, et `%shreminders_next_<nom>%` rend `placeholder-textes.chargement` : un menu qui s'ouvre quand il lit « none » (kits, votes) reste fermé. Un rappel échu dont la réclamation échoue est retenté 10 secondes plus tard.

Un rappel programmé pour un joueur connecté compte tout de suite, avant même son écriture : un kit que son rappel referme ne peut pas être repris pendant que la base écrit. Si elle ne répond pas, l'écriture est retentée toutes les 10 secondes.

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
