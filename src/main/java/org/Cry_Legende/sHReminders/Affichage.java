package org.Cry_Legende.sHReminders;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;

import java.time.Duration;

/** Montre un rappel à un joueur : titre et sous-titre, message, barre d'action, son. */
final class Affichage {

    /** Durées du titre, en ticks (section {@code titre} de config.yml). */
    record Temps(int entree, int duree, int sortie) {
        Title.Times times() {
            return Title.Times.times(Duration.ofMillis(entree * 50L), Duration.ofMillis(duree * 50L), Duration.ofMillis(sortie * 50L));
        }
    }

    private Affichage() {
    }

    /** Sur le fil du joueur. Un champ vide n'est pas montré ; le titre part dès que le titre ou le sous-titre est écrit. */
    static void montrer(Player joueur, Definitions.Affiche a, Temps temps, Textes textes) {
        if (!a.titre().isEmpty() || !a.sousTitre().isEmpty()) {
            joueur.showTitle(Title.title(composant(a.titre()), composant(a.sousTitre()), temps.times()));
        }
        if (!a.message().isEmpty()) {
            Component message = Textes.composant(a.message());
            if (!a.clic().isEmpty()) {
                String commande = a.clic().startsWith("/") ? a.clic() : "/" + a.clic();
                message = message.clickEvent(ClickEvent.runCommand(commande));
                String survol = textes.texte("click_hover", "%command%", commande);
                if (!survol.isEmpty()) {
                    message = message.hoverEvent(HoverEvent.showText(Textes.composant(survol)));
                }
            }
            joueur.sendMessage(message);
        }
        if (!a.barreAction().isEmpty()) {
            joueur.sendActionBar(Textes.composant(a.barreAction()));
        }
        if (a.son() != null) {
            joueur.playSound(joueur.getLocation(), a.son(), a.volume(), a.hauteur());
        }
    }

    private static Component composant(String texte) {
        return texte.isEmpty() ? Component.empty() : Textes.composant(texte);
    }
}
