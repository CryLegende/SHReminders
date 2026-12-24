package org.Cry_Legende.sHReminders;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.Cry_Legende.sHReminders.Definitions.Definition;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;
import java.util.UUID;

/**
 * %shreminders_next_&lt;nom&gt;% : temps restant avant le rappel du joueur dont le placeholder vaut &lt;nom&gt;.
 * %shreminders_notifications_&lt;groupe&gt;% : le joueur voit-il en jeu les rappels de ce groupe ?
 * %shreminders_absence% : les kits redevenus disponibles pendant son absence, dit une fois (vide s'il n'y en a pas).
 * <p>
 * Appelé depuis n'importe quel fil : ne lit que les rappels du joueur et des copies immuables.
 */
final class Placeholders extends PlaceholderExpansion {

    private final SHReminders plugin;

    Placeholders(SHReminders plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "shreminders";
    }

    @Override
    public @NotNull String getAuthor() {
        return String.join(", ", plugin.getPluginMeta().getAuthors());
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer joueur, @NotNull String params) {
        if (joueur == null) {
            return "none";
        }
        UUID uuid = joueur.getUniqueId();
        if (params.equals("absence")) {
            return plugin.moteur().absence(uuid);
        }
        if (params.startsWith("notifications_")) {
            Coupures coupures = plugin.coupures();
            boolean voit = coupures == null || !coupures.coupe(uuid, params.substring("notifications_".length()));
            return plugin.textes().placeholder(voit ? "placeholder_notifications_on" : "placeholder_notifications_off");
        }
        if (params.startsWith("next_") && !plugin.moteur().charge()) {
            // rien n'est encore lu : « aucun rappel » rouvrirait à tous les kits que leur rappel tient fermés
            return plugin.texteEtat("chargement");
        }
        if (params.startsWith("next_")) {
            String nom = params.substring("next_".length()).toLowerCase(Locale.ROOT);
            Rappels rappels = plugin.moteur().rappels();
            for (Definition def : plugin.definitions().duPlaceholder(nom)) {
                Rappel r = rappels.de(uuid, def.id());
                if (r != null) {
                    return etat(r);
                }
            }
        }
        return plugin.texteEtat("absent");
    }

    private String etat(Rappel r) {
        if (r.declenche() && !r.repete()) {
            return plugin.texteEtat("declenche");
        }
        if (r.declenche() && r.repete() && r.repetitionsMax() != -1 && r.repetitions() >= r.repetitionsMax()) {
            return plugin.texteEtat("repetitions-finies");
        }
        long restant = Math.max(0, r.echeance() - System.currentTimeMillis());
        if (restant == 0 && r.declenche()) {
            return plugin.texteEtat("principal-passe");
        }
        return plugin.textes().compteARebours(restant);
    }
}
