package org.Cry_Legende.sHReminders;

import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Les rappels décrits dans la section {@code rappels} de config.yml, lus une fois par chargement.
 */
final class Definitions {

    /** Groupe d'un rappel : lettres minuscules, chiffres, tiret et tiret bas, 32 caractères au plus. */
    static final Pattern GROUPE = Pattern.compile("[a-z0-9_-]{1,32}");
    /** Délai d'un rappel qui n'en écrit pas. */
    private static final int DELAI_MINUTES = 90;

    /** Ce que voit et entend le joueur : un champ vide n'est pas montré, un son null n'est pas joué. */
    record Affiche(String titre, String sousTitre, String message, String barreAction, String clic, Sound son, float volume,
                   float hauteur) {
    }

    /** Un rappel de config.yml. */
    record Definition(String id, long delaiMs, String commande, Affiche affiche, String placeholder, String groupe,
                      boolean repete, long intervalleMs, int repetitionsMax, String commandeRepetition, Affiche afficheRepetition) {
    }

    private final Map<String, Definition> parId;
    // Nom de placeholder en minuscules -> rappels, dans l'ordre du fichier
    private final Map<String, List<Definition>> parPlaceholder;

    private Definitions(Map<String, Definition> parId) {
        this.parId = parId;
        Map<String, List<Definition>> index = new LinkedHashMap<>();
        for (Definition def : parId.values()) {
            index.computeIfAbsent(nomPlaceholder(def), n -> new ArrayList<>(1)).add(def);
        }
        this.parPlaceholder = index;
    }

    static Definitions vide() {
        return new Definitions(Map.of());
    }

    /**
     * Lit la section {@code rappels}. Un identifiant qui contient un point (« Vote N°2 (top-serveurs.net) ») est découpé
     * en sous-sections par le lecteur YAML : une section qui ne porte que des sous-sections est un morceau d'identifiant,
     * une section qui porte au moins une valeur est un rappel. Les valeurs par défaut du jar ne sont jamais lues ici.
     */
    static Definitions lire(ConfigurationSection rappels, Logger journal) {
        Map<String, Definition> parId = new LinkedHashMap<>();
        if (rappels != null) {
            parcourir(rappels, "", parId, journal);
        }
        return new Definitions(parId);
    }

    private static void parcourir(ConfigurationSection section, String prefixe, Map<String, Definition> parId, Logger journal) {
        for (String cle : section.getKeys(false)) {
            ConfigurationSection enfant = section.getConfigurationSection(cle);
            if (enfant == null) {
                continue;
            }
            String id = prefixe + cle;
            if (porteUneValeur(enfant)) {
                parId.put(id, definition(id, enfant, journal));
            } else {
                parcourir(enfant, id + ".", parId, journal);
            }
        }
    }

    private static boolean porteUneValeur(ConfigurationSection section) {
        for (String cle : section.getKeys(false)) {
            if (!section.isConfigurationSection(cle) || cle.equals("repetition")) {
                return true;
            }
        }
        return false;
    }

    private static Definition definition(String id, ConfigurationSection s, Logger journal) {
        String groupe = normaliser(texte(s, "groupe"));
        if (!groupe.isEmpty() && !GROUPE.matcher(groupe).matches()) {
            journal.warning("Rappel « " + id + " » : groupe « " + groupe + " » invalide (minuscules, chiffres, - et _, 32 caractères au plus).");
        }
        if (!(s.get("delai-minutes") instanceof Number)) {
            // le délai d'un kit : un texte (« 2 jours ») le rouvrirait bien trop tôt sans que personne le sache
            journal.warning("Rappel « " + id + " » : delai-minutes absent ou pas un nombre, " + DELAI_MINUTES + " minutes utilisées.");
        }
        ConfigurationSection r = s.getConfigurationSection("repetition");
        boolean repete = r != null && booleen(r, "active", false);
        long intervalle = repete ? entier(r, "intervalle-minutes", 5) * 60_000L : 0L;
        int max = repete ? entier(r, "nombre", -1) : 0;
        Affiche principale = affiche(id, s, journal, "");
        return new Definition(id,
                entier(s, "delai-minutes", DELAI_MINUTES) * 60_000L,
                texte(s, "commande"),
                principale,
                texte(s, "placeholder"),
                groupe,
                repete, intervalle, max,
                r == null ? "" : texte(r, "commande"),
                r == null ? new Affiche("", "", "", "", "", null, 1f, 1f) : affiche(id + " (répétition)", r, journal, principale.clic()));
    }

    /** « clic » absent d'une répétition : celui du rappel principal. */
    private static Affiche affiche(String nom, ConfigurationSection s, Logger journal, String clicParDefaut) {
        String brut = texte(s, "son");
        Sound son = null;
        if (!sansSon(brut)) {
            son = NomsJeu.son(brut, null, null);
            if (son == null) {
                journal.warning("Rappel « " + nom + " » : son « " + brut + " » inconnu, le rappel part sans son.");
            }
        }
        return new Affiche(texte(s, "titre"), texte(s, "sous-titre"), texte(s, "message"), texte(s, "barre-action"),
                texte(s, "clic").isEmpty() ? clicParDefaut : texte(s, "clic"), son, (float) decimal(s, "son-volume", 1.0), (float) decimal(s, "son-hauteur", 1.0));
    }

    /** Son vide ou none : le rappel part sans son. */
    static boolean sansSon(String brut) {
        return brut == null || brut.isBlank() || brut.trim().equalsIgnoreCase("none");
    }

    /** Groupe tel qu'écrit, en minuscules ; vide si le rappel n'en a pas. */
    static String normaliser(String groupe) {
        return groupe == null ? "" : groupe.trim().toLowerCase(Locale.ROOT);
    }

    // Lectures sans les valeurs par défaut du jar : un rappel n'hérite jamais d'un rappel d'exemple
    private static String texte(ConfigurationSection s, String cle) {
        Object v = s.contains(cle, true) ? s.get(cle) : null;
        return v == null ? "" : String.valueOf(v);
    }

    private static int entier(ConfigurationSection s, String cle, int defaut) {
        return s.contains(cle, true) && s.get(cle) instanceof Number n ? n.intValue() : defaut;
    }

    private static double decimal(ConfigurationSection s, String cle, double defaut) {
        return s.contains(cle, true) && s.get(cle) instanceof Number n ? n.doubleValue() : defaut;
    }

    private static boolean booleen(ConfigurationSection s, String cle, boolean defaut) {
        return s.contains(cle, true) && s.get(cle) instanceof Boolean b ? b : defaut;
    }

    /** Nom du placeholder {@code %shreminders_next_<nom>%} : sa clé placeholder, sinon l'identifiant en minuscules sans signes. */
    static String nomPlaceholder(Definition def) {
        if (!def.placeholder().isBlank()) {
            return def.placeholder().trim().toLowerCase(Locale.ROOT);
        }
        return def.id().replaceAll("[^a-zA-Z0-9]", "").toLowerCase(Locale.ROOT);
    }

    Definition get(String id) {
        return parId.get(id);
    }

    boolean contient(String id) {
        return parId.containsKey(id);
    }

    Collection<Definition> toutes() {
        return parId.values();
    }

    int nombre() {
        return parId.size();
    }

    /** Les rappels d'un nom de placeholder (en minuscules), dans l'ordre du fichier. */
    List<Definition> duPlaceholder(String nom) {
        return parPlaceholder.getOrDefault(nom, List.of());
    }

    /** Groupes écrits dans config.yml. */
    List<String> groupes() {
        return parId.values().stream().map(Definition::groupe).filter(g -> !g.isEmpty()).distinct().sorted().toList();
    }
}
