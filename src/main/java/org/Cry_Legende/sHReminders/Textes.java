package org.Cry_Legende.sHReminders;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Textes de messages.yml, codes couleur {@code &}. Le fichier du jar sert de valeurs par défaut : une clé absente du
 * fichier du serveur garde le texte du jar, une valeur vide posée exprès n'est pas envoyée.
 */
final class Textes {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&').hexCharacter('#').hexColors().build();
    private static final String CODES = "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx";

    private final YamlConfiguration fichier;
    private final String[] unites;

    Textes(YamlConfiguration fichier) {
        this.fichier = fichier;
        this.unites = new String[]{couleurs(texte("countdown_days")), couleurs(texte("countdown_hours")),
                couleurs(texte("countdown_minutes")), couleurs(texte("countdown_seconds"))};
    }

    /** Texte de la clé pour un placeholder : codes {@code &} changés en codes {@code §}. */
    String placeholder(String cle) {
        return couleurs(texte(cle));
    }

    /** Le texte brut de la clé, variables remplacées (par paires). */
    String texte(String cle, String... remplacements) {
        String texte = fichier.getString(cle);
        if (texte == null) {
            return "";
        }
        for (int i = 0; i + 1 < remplacements.length; i += 2) {
            texte = texte.replace(remplacements[i], remplacements[i + 1]);
        }
        return texte;
    }

    /** Envoie le message de la clé ; un message vide n'est pas envoyé. */
    void envoyer(CommandSender a, String cle, String... remplacements) {
        String texte = texte(cle, remplacements);
        if (!texte.isEmpty()) {
            a.sendMessage(composant(texte));
        }
    }

    static Component composant(String texte) {
        return LEGACY.deserialize(texte);
    }

    /** Codes {@code &} changés en codes {@code §}, comme le fait le jeu pour une commande. */
    static String couleurs(String texte) {
        char[] c = texte.toCharArray();
        for (int i = 0; i < c.length - 1; i++) {
            if (c[i] == '&' && CODES.indexOf(c[i + 1]) > -1) {
                c[i] = '§';
                c[i + 1] = Character.toLowerCase(c[i + 1]);
            }
        }
        return new String(c);
    }

    /** Temps restant : chaque unité non nulle suivie de son abréviation (2h 5min 3s), les secondes seules sous la minute. */
    String compteARebours(long restantMs) {
        return compteARebours(restantMs, unites);
    }

    static String compteARebours(long restantMs, String[] unites) {
        long secondes = Math.max(0, restantMs) / 1000;
        long jours = secondes / 86400;
        long heures = (secondes % 86400) / 3600;
        long minutes = (secondes % 3600) / 60;
        long s = secondes % 60;
        StringBuilder sb = new StringBuilder();
        if (jours > 0) {
            sb.append(jours).append(unites[0]).append(' ');
        }
        if (heures > 0) {
            sb.append(heures).append(unites[1]).append(' ');
        }
        if (minutes > 0) {
            sb.append(minutes).append(unites[2]).append(' ');
        }
        if (s > 0 || sb.isEmpty()) {
            sb.append(s).append(unites[3]);
        }
        return sb.toString().trim();
    }

    /** Durée pour /shreminders list : heures et minutes, ou minutes et secondes sous l'heure. */
    static String duree(long ms) {
        long secondes = Math.max(0, ms / 1000);
        if (secondes >= 3600) {
            return secondes / 3600 + " h " + (secondes / 60) % 60 + " min";
        }
        return secondes / 60 + " min " + secondes % 60 + " s";
    }
}
