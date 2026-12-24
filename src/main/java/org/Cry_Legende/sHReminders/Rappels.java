package org.Cry_Legende.sHReminders;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Les rappels en attente, en mémoire : la copie de la base que lisent les placeholders et le planificateur.
 * <p>
 * Rangés par joueur pour que le placeholder d'un joueur ne regarde que ses rappels, et dans une file triée par heure
 * pour que le planificateur ne regarde que ceux qui sont dus. Une répétition due pour un joueur absent attend sa
 * connexion à part, sans être revue à chaque seconde.
 * <p>
 * Lecture depuis n'importe quel fil, sans attendre ; chaque changement prend le verrou.
 */
final class Rappels {

    private record Entree(long du, Rappel rappel) {
    }

    private final Map<UUID, Map<String, Rappel>> parJoueur = new ConcurrentHashMap<>();
    private volatile int nombre;

    // Sous le verrou. Une entrée dont le rappel a été remplacé ou retiré entre-temps est ignorée à sa sortie.
    private final PriorityQueue<Entree> file = new PriorityQueue<>(Comparator.comparingLong(Entree::du));
    private final Map<UUID, List<Rappel>> enAttente = new HashMap<>();

    /** Le rappel {@code id} du joueur, ou null. */
    Rappel de(UUID joueur, String id) {
        Map<String, Rappel> siens = parJoueur.get(joueur);
        return siens == null ? null : siens.get(id);
    }

    /** Les rappels en attente du joueur (vue vivante, à ne pas modifier). */
    java.util.Collection<Rappel> duJoueur(UUID joueur) {
        Map<String, Rappel> siens = parJoueur.get(joueur);
        return siens == null ? List.of() : siens.values();
    }

    /** Copie de tous les rappels. */
    List<Rappel> tous() {
        List<Rappel> tous = new ArrayList<>(nombre);
        for (Map<String, Rappel> siens : parJoueur.values()) {
            tous.addAll(siens.values());
        }
        return tous;
    }

    int nombre() {
        return nombre;
    }

    /** Ajoute ou remplace un rappel. */
    synchronized void mettre(Rappel rappel) {
        Rappel avant = parJoueur.computeIfAbsent(rappel.joueur(), j -> new ConcurrentHashMap<>()).put(rappel.id(), rappel);
        if (avant == null) {
            nombre++;
        }
        enFile(rappel, rappel.du());
    }

    /** Retire ce rappel s'il est toujours celui du joueur. */
    synchronized void retirer(Rappel rappel) {
        Map<String, Rappel> siens = parJoueur.get(rappel.joueur());
        if (siens != null && siens.remove(rappel.id(), rappel)) {
            nombre--;
            if (siens.isEmpty()) {
                parJoueur.remove(rappel.joueur(), siens);
            }
        }
    }

    /** Remplace ce rappel par {@code suivant} (ou le retire si {@code suivant} est null), s'il est toujours actuel. */
    synchronized void remplacer(Rappel rappel, Rappel suivant) {
        if (!actuel(rappel)) {
            return;
        }
        if (suivant == null) {
            retirer(rappel);
        } else {
            mettre(suivant);
        }
    }

    /** Vrai si ce rappel est toujours celui du joueur (pas remplacé, pas retiré). */
    boolean actuel(Rappel rappel) {
        return de(rappel.joueur(), rappel.id()) == rappel;
    }

    synchronized void remplacerTout(Collection<Rappel> rappels) {
        parJoueur.clear();
        int n = 0;
        for (Rappel rappel : rappels) {
            if (parJoueur.computeIfAbsent(rappel.joueur(), j -> new ConcurrentHashMap<>()).put(rappel.id(), rappel) == null) {
                n++;
            }
        }
        nombre = n;
        refaireFile();
    }

    /** Remet tous les rappels dans la file, ceux qui attendaient leur joueur compris. */
    synchronized void refaireFile() {
        file.clear();
        enAttente.clear();
        for (Map<String, Rappel> siens : parJoueur.values()) {
            for (Rappel rappel : siens.values()) {
                enFile(rappel, rappel.du());
            }
        }
    }

    /** Sort de la file les rappels dus à cette heure, dans l'ordre de leur heure. */
    synchronized List<Rappel> echus(long maintenant) {
        List<Rappel> dus = new ArrayList<>();
        Entree tete;
        while ((tete = file.peek()) != null && tete.du() <= maintenant) {
            file.poll();
            if (actuel(tete.rappel())) {
                dus.add(tete.rappel());
            }
        }
        return dus;
    }

    /** Remet un rappel dans la file pour plus tard (base injoignable). */
    synchronized void reporter(Rappel rappel, long du) {
        if (actuel(rappel)) {
            enFile(rappel, du);
        }
    }

    /** Une répétition due attend la connexion de son joueur. */
    synchronized void garer(Rappel rappel) {
        enAttente.computeIfAbsent(rappel.joueur(), j -> new ArrayList<>(2)).add(rappel);
    }

    /** Le joueur vient d'arriver : ses répétitions en attente repartent dans la file. */
    synchronized void reveiller(UUID joueur, long maintenant) {
        List<Rappel> attente = enAttente.remove(joueur);
        if (attente == null) {
            return;
        }
        for (Rappel rappel : attente) {
            if (actuel(rappel)) {
                enFile(rappel, Math.min(rappel.du(), maintenant));
            }
        }
    }

    /** Taille de la file et nombre de joueurs dont des répétitions attendent la connexion. */
    synchronized int[] etat() {
        return new int[]{file.size(), enAttente.size()};
    }

    private void enFile(Rappel rappel, long du) {
        if (du != Long.MAX_VALUE) {
            file.add(new Entree(du, rappel));
        }
    }
}
