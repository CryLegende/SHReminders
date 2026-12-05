package org.Cry_Legende.sHReminders;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * /shreminders. La forme courte /shreminders &lt;joueur&gt; &lt;id&gt; vaut /shreminders schedule &lt;joueur&gt; &lt;id&gt; :
 * un premier argument qui n'est pas une sous-commande est pris pour un pseudo.
 */
final class Commande implements TabExecutor {

    private static final List<String> SOUS_COMMANDES = List.of("schedule", "import", "reload", "list", "notifications");
    // Lignes affichées au plus par /shreminders list
    private static final int LIGNES = 15;

    private final SHReminders plugin;

    Commande(SHReminders plugin) {
        this.plugin = plugin;
    }

    /** Les sous-commandes que l'expéditeur peut utiliser, dans l'ordre d'affichage. */
    private static List<String> permises(CommandSender a) {
        return SOUS_COMMANDES.stream().filter(sc -> a.hasPermission("shreminders.admin." + sc)).toList();
    }

    @Override
    public boolean onCommand(@NotNull CommandSender a, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        Textes textes = plugin.textes();
        List<String> permises = permises(a);
        if (permises.isEmpty()) {
            textes.envoyer(a, "no_permission");
            return true;
        }
        String premier = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (!SOUS_COMMANDES.contains(premier)) {
            // forme courte : /shreminders <joueur> <id> (l'identifiant peut contenir des espaces)
            if (args.length < 2 || !permises.contains("schedule")) {
                textes.envoyer(a, "usage", "%subcommands%", String.join("|", permises));
            } else {
                plugin.moteur().programmer(a, args[0], String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
            }
            return true;
        }
        if (!permises.contains(premier)) {
            textes.envoyer(a, "usage", "%subcommands%", String.join("|", permises));
            return true;
        }
        switch (premier) {
            case "schedule" -> {
                if (args.length < 3) {
                    textes.envoyer(a, "schedule_usage");
                } else {
                    plugin.moteur().programmer(a, args[1], String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                }
            }
            case "import" -> plugin.reprendre(a);
            case "reload" -> plugin.recharger(a);
            case "notifications" -> notifications(a, args);
            default -> lister(a, args);
        }
        return true;
    }

    /** Sans argument : le nombre de rappels en attente par identifiant ; avec un joueur : ses rappels. */
    private void lister(CommandSender a, String[] args) {
        Textes textes = plugin.textes();
        long maintenant = System.currentTimeMillis();
        List<Rappel> tous = plugin.moteur().rappels().tous();
        if (args.length >= 2) {
            String pseudo = args[1];
            List<Rappel> siens = tous.stream()
                    .filter(r -> r.pseudo() != null && r.pseudo().equalsIgnoreCase(pseudo))
                    .sorted(Comparator.comparing(Rappel::id))
                    .toList();
            if (siens.isEmpty()) {
                textes.envoyer(a, "list_player_none", "%player%", pseudo);
                return;
            }
            textes.envoyer(a, "list_player_header", "%player%", siens.get(0).pseudo(), "%count%", String.valueOf(siens.size()));
            for (Rappel r : siens.subList(0, Math.min(LIGNES, siens.size()))) {
                String principal = r.declenche() ? textes.texte("list_main_done") : textes.texte("list_main_in", "%time%", Textes.duree(r.echeance() - maintenant));
                String repetitions = !r.repete() ? textes.texte("list_repeat_none")
                        : textes.texte(r.repetitionsMax() > 0 ? "list_repeat_max" : "list_repeat_endless",
                        "%done%", String.valueOf(r.repetitions()), "%max%", String.valueOf(r.repetitionsMax()));
                textes.envoyer(a, "list_reminder", "%id%", r.id(), "%main%", principal, "%repeats%", repetitions);
            }
            if (siens.size() > LIGNES) {
                textes.envoyer(a, "list_more", "%more%", String.valueOf(siens.size() - LIGNES));
            }
            return;
        }
        if (tous.isEmpty()) {
            textes.envoyer(a, "list_empty");
            return;
        }
        Map<String, Integer> parId = new TreeMap<>();
        for (Rappel r : tous) {
            parId.merge(r.id(), 1, Integer::sum);
        }
        textes.envoyer(a, "list_summary", "%count%", String.valueOf(tous.size()));
        int montres = 0;
        for (Map.Entry<String, Integer> e : parId.entrySet()) {
            if (montres++ >= LIGNES) {
                textes.envoyer(a, "list_more", "%more%", String.valueOf(parId.size() - LIGNES));
                break;
            }
            textes.envoyer(a, "list_id", "%id%", e.getKey(), "%count%", String.valueOf(e.getValue()));
        }
    }

    /**
     * /shreminders notifications &lt;joueur&gt; : les groupes de rappels que le joueur a coupés.
     * /shreminders notifications &lt;joueur&gt; &lt;groupe&gt; &lt;activer|desactiver&gt; : rétablit ou coupe un groupe pour lui.
     */
    private void notifications(CommandSender a, String[] args) {
        Textes textes = plugin.textes();
        Coupures coupures = plugin.coupures();
        if (coupures == null) {
            textes.envoyer(a, "notifications_inactive");
            return;
        }
        boolean voir = args.length == 2;
        String action = args.length == 4 ? args[3].toLowerCase(Locale.ROOT) : "";
        String groupe = args.length == 4 ? Definitions.normaliser(args[2]) : "";
        if (!voir && (args.length != 4 || !Definitions.GROUPE.matcher(groupe).matches() || !(action.equals("activer") || action.equals("desactiver")))) {
            textes.envoyer(a, "notifications_usage");
            return;
        }
        // Joueur connecté, puis déjà venu sur ce serveur, sinon UUID hors ligne du pseudo tapé (celui du réseau)
        Player enLigne = Bukkit.getPlayerExact(args[1]);
        OfflinePlayer connu = enLigne != null ? enLigne : Bukkit.getOfflinePlayerIfCached(args[1]);
        String pseudo = connu != null && connu.getName() != null ? connu.getName() : args[1];
        UUID joueur = connu != null ? connu.getUniqueId() : Coupures.uuidHorsLigne(pseudo);

        if (voir) {
            List<String> groupes = coupures.groupesDe(joueur);
            if (groupes.isEmpty()) {
                textes.envoyer(a, "notifications_none", "%player%", pseudo);
            } else {
                textes.envoyer(a, "notifications_list", "%player%", pseudo, "%groups%", String.join(", ", groupes));
            }
            return;
        }
        boolean couper = action.equals("desactiver");
        coupures.changer(joueur, pseudo, groupe, couper).whenComplete((ok, erreur) -> plugin.moteur().surFilPrincipal(() -> {
            if (erreur != null) {
                plugin.getLogger().warning("Réglage des rappels de " + pseudo + " non enregistré : " + erreur.getMessage());
                textes.envoyer(a, "notifications_error");
            } else {
                textes.envoyer(a, couper ? "notifications_muted" : "notifications_unmuted", "%player%", pseudo, "%group%", groupe);
            }
        }));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender a, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        List<String> permises = permises(a);
        List<String> propositions = new ArrayList<>();
        String saisie = args[args.length - 1].toLowerCase(Locale.ROOT);
        String premier = args[0].toLowerCase(Locale.ROOT);
        boolean programme = permises.contains("schedule");

        if (args.length == 1) {
            propositions.addAll(permises);
            if (programme) {
                propositions.addAll(pseudos());
            }
        } else if (args.length == 2 && (premier.equals("list") && permises.contains("list") || premier.equals("schedule") && programme
                || premier.equals("notifications") && permises.contains("notifications"))) {
            propositions.addAll(pseudos());
        } else if (premier.equals("notifications") && permises.contains("notifications") && (args.length == 3 || args.length == 4)) {
            propositions.addAll(args.length == 3 ? plugin.definitions().groupes() : List.of("activer", "desactiver"));
        } else if (programme && (args.length == 2 && !SOUS_COMMANDES.contains(premier) || args.length == 3 && premier.equals("schedule"))) {
            // un identifiant qui contient un espace ne se complète pas : l'espace sépare les arguments
            plugin.definitions().toutes().stream().map(Definitions.Definition::id).filter(id -> id.indexOf(' ') < 0).forEach(propositions::add);
        }
        return propositions.stream().filter(p -> p.toLowerCase(Locale.ROOT).startsWith(saisie)).sorted().distinct().toList();
    }

    private static List<String> pseudos() {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
    }
}
