package org.Cry_Legende.sHReminders;

import java.util.UUID;

/**
 * Un rappel programmé pour un joueur, tel qu'il est en base. Immuable : chaque changement donne un nouveau rappel, ce qui
 * laisse les placeholders le lire depuis n'importe quel fil.
 *
 * @param joueur              UUID du joueur
 * @param pseudo              pseudo du joueur au moment de la programmation
 * @param id                  identifiant du rappel dans config.yml
 * @param echeance            heure du rappel principal (millisecondes)
 * @param declenche           le rappel principal est passé
 * @param repete              le rappel se répète après le rappel principal
 * @param intervalleMs        temps entre deux répétitions
 * @param repetitionsMax      nombre de répétitions ; 0 ou -1 : sans fin
 * @param repetitions         répétitions déjà faites
 * @param prochaineRepetition heure de la répétition suivante
 */
record Rappel(UUID joueur, String pseudo, String id, long echeance, boolean declenche, boolean repete, long intervalleMs,
              int repetitionsMax, int repetitions, long prochaineRepetition) {

    /** Heure à laquelle il faut s'en occuper : le rappel principal, puis chaque répétition. */
    long du() {
        if (!declenche) {
            return echeance;
        }
        return repete ? prochaineRepetition : Long.MAX_VALUE;
    }

    /** Vrai si la répétition faite à {@code faites} répétitions déjà comptées est la dernière. */
    static boolean derniere(int faites, int max) {
        return max > 0 && faites + 1 >= max;
    }

    Rappel principalPasse(long prochaine) {
        return new Rappel(joueur, pseudo, id, echeance, true, repete, intervalleMs, repetitionsMax, repetitions, prochaine);
    }

    Rappel repetitionFaite(long prochaine) {
        return new Rappel(joueur, pseudo, id, echeance, true, repete, intervalleMs, repetitionsMax, repetitions + 1, prochaine);
    }
}
