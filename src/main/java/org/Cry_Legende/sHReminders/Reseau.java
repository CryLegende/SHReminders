package org.Cry_Legende.sHReminders;

import com.google.gson.JsonObject;
import org.Cry_Legende.sHReminders.network.NetBus;
import org.Cry_Legende.sHReminders.network.ShNetworkBus;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Plusieurs serveurs de jeu sur la même base, avec SHNetwork. Seule {@link ShNetworkBus} connaît SHNetwork : sans lui,
 * cette classe n'est jamais chargée.
 * <p>
 * Messages du canal {@code reseau.canal} :
 * <ul>
 *   <li>{@code changed} {@code {uuid, id}} : ce rappel a changé en base, le relire ;</li>
 *   <li>{@code fire} {@code {uuid, id}} : le rappel principal vient de passer ; le serveur où se trouve le joueur le lui
 *       montre ;</li>
 *   <li>{@code reload} : tous les rappels ont changé (reprise de reminders.yml), tout relire.</li>
 * </ul>
 */
final class Reseau {

    private final NetBus bus;
    private final String canal;
    private final String tableComptes;

    private Reseau(NetBus bus, String canal, String tableComptes) {
        this.bus = bus;
        this.canal = canal;
        this.tableComptes = tableComptes;
    }

    static Reseau ouvrir(String canal, String tableComptes) {
        return new Reseau(ShNetworkBus.open(), canal, tableComptes == null ? "" : tableComptes.trim());
    }

    /** Écoute le canal ; les messages arrivent sur le fil principal. */
    void ecouter(Consumer<JsonObject> recepteur) {
        bus.listen(canal, recepteur, true);
    }

    void changed(UUID joueur, String id) {
        bus.publish(canal, message("changed", joueur, id));
    }

    void fire(UUID joueur, String id) {
        bus.publish(canal, message("fire", joueur, id));
    }

    void reload() {
        JsonObject json = new JsonObject();
        json.addProperty("type", "reload");
        bus.publish(canal, json);
    }

    /** Joueur connecté sur un serveur du réseau, retrouvé par son pseudo. */
    Optional<NetBus.Found> trouver(String pseudo) {
        return bus.find(pseudo);
    }

    /** Pseudo d'un joueur connecté sur un serveur du réseau. */
    Optional<String> pseudoEnLigne(UUID joueur) {
        return bus.onlineName(joueur);
    }

    String tableComptes() {
        return tableComptes;
    }

    private static JsonObject message(String type, UUID joueur, String id) {
        JsonObject json = new JsonObject();
        json.addProperty("type", type);
        json.addProperty("uuid", joueur.toString());
        json.addProperty("id", id);
        return json;
    }
}
