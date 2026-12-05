-- Tables de SHReminders. Le plugin les crée seul au démarrage si l'utilisateur de base-de-donnees a le droit CREATE ;
-- ce fichier sert à les créer à la main et à ne donner à l'utilisateur que les droits de lecture et d'écriture.
--
-- Utilisation : remplacer minecraft par la base de base-de-donnees.url, puis  mysql -u root < sql/schema.sql

-- Un rappel en attente par joueur et par identifiant de config.yml. Le déclenchement est réclamé par une instruction
-- UPDATE ou DELETE dont la condition porte sur l'état lu (rappel principal pas encore passé à telle heure, ou répétition
-- à tel numéro et telle heure) : avec plusieurs serveurs sur la même base, un seul touche la ligne, c'est lui qui lance
-- la commande du rappel.
CREATE TABLE IF NOT EXISTS minecraft.shreminders_rappels (
    uuid              CHAR(36)     NOT NULL,                  -- uuid du joueur
    reminder_id       VARCHAR(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL, -- identifiant du rappel dans config.yml
    player_name       VARCHAR(64)  NULL,                      -- pseudo du joueur à la programmation
    main_trigger_time BIGINT       NOT NULL,                  -- heure du rappel principal, en millisecondes depuis 1970
    main_triggered    TINYINT(1)   NOT NULL DEFAULT 0,        -- 1 une fois le rappel principal passé
    repeat_enabled    TINYINT(1)   NOT NULL DEFAULT 0,        -- 1 si le rappel a des répétitions
    repeat_delay      BIGINT       NOT NULL DEFAULT 0,        -- temps entre deux répétitions, en millisecondes
    max_repeat        INT          NOT NULL DEFAULT 0,        -- nombre de répétitions (-1 ou 0 : sans fin)
    repeat_count      INT          NOT NULL DEFAULT 0,        -- répétitions déjà faites
    next_repeat_time  BIGINT       NOT NULL DEFAULT 0,        -- heure de la prochaine répétition, en millisecondes depuis 1970
    PRIMARY KEY (uuid, reminder_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- Groupes de rappels coupés par les joueurs : une ligne par joueur et par groupe. Le site peut l'écrire aussi.
CREATE TABLE IF NOT EXISTS minecraft.shreminders_muted (
    uuid           CHAR(36)    NOT NULL,
    reminder_group VARCHAR(32) NOT NULL,
    player_name    VARCHAR(16) NOT NULL,
    muted_at       TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (uuid, reminder_group)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
