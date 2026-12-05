package org.Cry_Legende.sHReminders;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Les groupes de rappels que les joueurs ont coupés (clé {@code groupe} d'un rappel). Un joueur qui a coupé un groupe ne
 * voit plus en jeu les rappels de ce groupe ; leur commande console part quand même.
 * <p>
 * La table peut être écrite par d'autres outils (le site) : elle est relue en entier toutes les
 * {@code preferences.relecture-secondes}, et les rappels ne consultent qu'une copie en mémoire. Si la base ne répond
 * plus, la dernière copie lue reste en place.
 */
final class Coupures {

    private final Base base;
    /** « uuid:groupe » des groupes coupés ; remplacée en entier à chaque relecture. */
    private volatile Set<String> coupes = Set.of();

    Coupures(Base base) {
        this.base = base;
    }

    /** Relit la table ; passe par le fil de la base, après les écritures déjà demandées. */
    CompletableFuture<Void> relire() {
        return base.async(() -> {
            coupes = Set.copyOf(base.coupes());
            return null;
        });
    }

    /** Le joueur a coupé ce groupe. Un rappel sans groupe n'est jamais coupé. */
    boolean coupe(UUID joueur, String groupe) {
        String g = Definitions.normaliser(groupe);
        return !g.isEmpty() && coupes.contains(joueur + ":" + g);
    }

    /** Groupes coupés par ce joueur, d'après la dernière lecture. */
    List<String> groupesDe(UUID joueur) {
        String prefixe = joueur + ":";
        List<String> groupes = new ArrayList<>();
        for (String cle : coupes) {
            if (cle.startsWith(prefixe)) {
                groupes.add(cle.substring(prefixe.length()));
            }
        }
        groupes.sort(null);
        return groupes;
    }

    /** Coupe ou rétablit un groupe pour un joueur, puis met la copie en mémoire à jour. */
    CompletableFuture<Void> changer(UUID joueur, String pseudo, String groupe, boolean coupe) {
        String g = Definitions.normaliser(groupe);
        return base.async(() -> {
            base.couper(joueur, pseudo, g, coupe);
            Set<String> suivant = new HashSet<>(coupes);
            if (coupe) {
                suivant.add(joueur + ":" + g);
            } else {
                suivant.remove(joueur + ":" + g);
            }
            coupes = Set.copyOf(suivant);
            return null;
        });
    }

    /** UUID hors ligne d'un pseudo avec sa casse, celui de tous les serveurs du réseau. */
    static UUID uuidHorsLigne(String pseudo) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + pseudo).getBytes(StandardCharsets.UTF_8));
    }
}
