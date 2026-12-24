package org.Cry_Legende.sHReminders;

import org.Cry_Legende.sHReminders.Definitions.Definition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;

/**
 * Les rappels sans répétition tombés pendant que le joueur n'était pas là (les kits) : gardés en base « passés »
 * jusqu'à sa connexion, où ils se lisent une fois.
 *
 * @param clic les rappels concernés : ceux dont le clic lance cette commande
 * @param ageMs au-delà de cet âge, on n'en parle plus ; 0 : rien n'est gardé
 */
record Absence(String clic, long ageMs) {

    static final Absence ETEINTE = new Absence("", 0);

    static Absence lire(String clic, int jours) {
        return new Absence(clic == null ? "" : clic.trim(), Math.max(0, jours) * 86_400_000L);
    }

    boolean concerne(Definition def) {
        return def != null && ageMs > 0 && !clic.isEmpty() && !def.repete() && def.affiche().clic().equalsIgnoreCase(clic);
    }

    /** Vrai pour un rappel passé qui attend d'être dit. */
    static boolean manque(Rappel r) {
        return r.declenche() && !r.repete();
    }

    /** Les noms à dire, par ordre alphabétique : rappels manqués, concernés et pas trop vieux. */
    List<String> aDire(Collection<Rappel> rappels, Function<String, Definition> definitions, long maintenant) {
        List<String> noms = new ArrayList<>();
        for (Rappel r : rappels) {
            if (manque(r) && maintenant - r.echeance() <= ageMs && concerne(definitions.apply(r.id()))) {
                noms.add(r.id());
            }
        }
        noms.sort(String.CASE_INSENSITIVE_ORDER);
        return noms;
    }
}
