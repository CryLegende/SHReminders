package org.Cry_Legende.sHReminders;

import org.Cry_Legende.sHReminders.Definitions.Affiche;
import org.Cry_Legende.sHReminders.Definitions.Definition;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Les rappels d'un même groupe qui tombent presque en même temps (deux votes au même délai) ne font qu'un : un rappel
 * attend ses voisins du groupe dus dans la fenêtre, au plus la durée de la fenêtre. Tout se passe sur le fil principal.
 */
final class Regroupement {

    /** Le rappel qui remplace plusieurs rappels d'un groupe (%count% = leur nombre). */
    record Texte(String titre, String sousTitre, String message, String barreAction, String clic) {
    }

    record Reglage(long fenetreMs, Map<String, Texte> groupes) {

        static final Reglage VIDE = new Reglage(0, Map.of());

        static Reglage lire(ConfigurationSection s) {
            if (s == null) {
                return VIDE;
            }
            Map<String, Texte> groupes = new LinkedHashMap<>();
            ConfigurationSection g = s.getConfigurationSection("groupes");
            if (g != null) {
                for (String nom : g.getKeys(false)) {
                    ConfigurationSection t = g.getConfigurationSection(nom);
                    if (t != null) {
                        groupes.put(Definitions.normaliser(nom), new Texte(t.getString("titre", ""), t.getString("sous-titre", ""),
                                t.getString("message", ""), t.getString("barre-action", ""), t.getString("clic", "")));
                    }
                }
            }
            return new Reglage(Math.max(0, s.getLong("fenetre-minutes", 2)) * 60_000L, groupes);
        }
    }

    private static final class Attente {
        /** Dans l'ordre d'arrivée, un par rappel. */
        final Map<String, Affiche> affiches = new LinkedHashMap<>();
        final Map<String, String> clics = new HashMap<>();
    }

    private final SHReminders plugin;
    private final Map<UUID, Map<String, Attente>> attentes = new HashMap<>();

    Regroupement(SHReminders plugin) {
        this.plugin = plugin;
    }

    /** Montre ce rappel tout de suite, ou le garde le temps que ses voisins du groupe tombent. */
    void montrer(Player joueur, Definition def, boolean repetition, Collection<Rappel> siens) {
        Affiche affiche = repetition ? def.afficheRepetition() : def.affiche();
        Reglage reglage = plugin.regroupement();
        if (reglage.fenetreMs() <= 0 || !reglage.groupes().containsKey(def.groupe())) {
            Affichage.montrer(joueur, affiche, plugin.tempsTitre(), plugin.textes());
            return;
        }
        UUID id = joueur.getUniqueId();
        String groupe = def.groupe();
        Attente attente = attentes.computeIfAbsent(id, j -> new HashMap<>()).get(groupe);
        boolean nouvelle = attente == null;
        if (nouvelle) {
            attente = new Attente();
            attentes.get(id).put(groupe, attente);
        }
        attente.affiches.put(def.id(), affiche);
        Definitions defs = plugin.definitions();
        if (!voisinAttendu(siens, attente.affiches.keySet(), r -> {
            Definition d = defs.get(r);
            return d != null && d.groupe().equals(groupe);
        }, System.currentTimeMillis(), reglage.fenetreMs())) {
            partir(id, groupe, attente);
        } else if (nouvelle) {
            // un voisin qui ne vient pas (base injoignable) ne retient jamais le rappel plus que la fenêtre
            Attente gardee = attente;
            Bukkit.getScheduler().runTaskLater(plugin, () -> partir(id, groupe, gardee), reglage.fenetreMs() / 50);
        }
    }

    /** Vrai si un autre rappel du groupe, pas encore gardé, tombe avant la fin de la fenêtre. */
    static boolean voisinAttendu(Collection<Rappel> siens, Set<String> gardes, Predicate<String> duGroupe, long maintenant, long fenetreMs) {
        for (Rappel r : siens) {
            if (!gardes.contains(r.id()) && r.du() <= maintenant + fenetreMs && duGroupe.test(r.id())) {
                return true;
            }
        }
        return false;
    }

    private void partir(UUID id, String groupe, Attente attente) {
        Map<String, Attente> siennes = attentes.get(id);
        if (siennes == null || !siennes.remove(groupe, attente)) {
            return;
        }
        if (siennes.isEmpty()) {
            attentes.remove(id);
        }
        Player joueur = Bukkit.getPlayer(id);
        Coupures coupures = plugin.coupures();
        if (joueur == null || (coupures != null && coupures.coupe(id, groupe))) {
            return;
        }
        Texte texte = plugin.regroupement().groupes().get(groupe);
        List<Affiche> affiches = new ArrayList<>(attente.affiches.values());
        Affichage.montrer(joueur, texte == null || affiches.size() == 1 ? affiches.get(0) : reunir(texte, affiches),
                plugin.tempsTitre(), plugin.textes());
    }

    /** Un seul titre (s'ils en avaient un), un seul message, une seule barre et le premier son. */
    static Affiche reunir(Texte texte, List<Affiche> affiches) {
        String n = String.valueOf(affiches.size());
        boolean titre = affiches.stream().anyMatch(a -> !a.titre().isEmpty() || !a.sousTitre().isEmpty());
        Affiche son = affiches.stream().filter(a -> a.son() != null).findFirst().orElse(affiches.get(0));
        String clic = !texte.clic().isEmpty() ? texte.clic() : affiches.get(0).clic();
        return new Affiche(titre ? texte.titre().replace("%count%", n) : "", titre ? texte.sousTitre().replace("%count%", n) : "",
                texte.message().replace("%count%", n), texte.barreAction().replace("%count%", n), clic,
                son.son(), son.volume(), son.hauteur());
    }

    void oublier(UUID joueur) {
        attentes.remove(joueur);
    }
}
