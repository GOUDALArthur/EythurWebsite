CREATE TABLE technique_card(id bigint PRIMARY KEY,image_url text,is_available boolean,technique_id bigint,
    rarity_id bigint,expansion_id bigint);
CREATE TABLE inventory_technique(
    user_id uuid NOT NULL,
    card_id bigint NOT NULL REFERENCES technique_card(id) ON UPDATE CASCADE,
    quantity_obtained smallint NOT NULL,
    quantity_held smallint NOT NULL DEFAULT 0 CHECK (quantity_held <= quantity_obtained),
    obtained_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, card_id)
);
REVOKE ALL ON inventory_technique FROM PUBLIC, anon, authenticated, service_role;
GRANT SELECT, INSERT, UPDATE ON inventory_technique TO service_role;
