-- Application catalogs reduced to the columns read by these services.
CREATE TABLE booster_level(id int PRIMARY KEY,label text,rank int,description text);
CREATE TABLE booster_family(id int PRIMARY KEY,name text,image_url text);
CREATE TABLE booster(id bigint PRIMARY KEY,name text,description text,price bigint,group_order int,
    token_low_range int,token_high_range int,player_number int,technique_number int,gold_coefficient real,
    cooldown_id int,group_id int,level_id int,family_id int);
CREATE TABLE booster_gain(id int PRIMARY KEY,low_range int,high_range int,drop_rate real);
CREATE TABLE booster_level_probability(booster_level_id int,card_rarity_id bigint,weight real);
CREATE TABLE booster_guaranteed_card(booster_id bigint,card_rarity_id bigint,type text,iteration int);
CREATE TABLE booster_team(booster_id bigint,team_id bigint);
CREATE TABLE team(id bigint PRIMARY KEY,name text,logo text,is_real boolean);
CREATE TABLE card_team(id_card bigint,id_team bigint,team_order smallint);
CREATE TABLE technique_card(id bigint PRIMARY KEY,image_url text,is_available boolean,technique_id bigint,
    rarity_id bigint,expansion_id bigint);
ALTER TABLE technique ADD name text DEFAULT 'test',ADD description text DEFAULT '',ADD power int DEFAULT 1,
    ADD element_id bigint DEFAULT 1,ADD type_id bigint DEFAULT 1,ADD mastery_id bigint DEFAULT 1,
    ADD blockade boolean DEFAULT false,ADD long_shot boolean DEFAULT false,ADD chain boolean DEFAULT false;
INSERT INTO booster_level VALUES(1,'basic',1,''),(2,'plus',2,'');
INSERT INTO booster_family VALUES(1,'test','');
INSERT INTO booster VALUES(1,'basic','',10,1,1,1,1,0,1,1,1,1,1),(2,'plus','',31,2,1,1,1,0,1,1,1,2,1);
INSERT INTO booster_level_probability VALUES(1,5,1),(2,5,1);
INSERT INTO team VALUES(1,'Team',NULL,true);
INSERT INTO card_team VALUES(5000000001,1,1);
INSERT INTO booster_gain VALUES(1,50,50,1);

UPDATE user_data SET gold=100;
INSERT INTO user_data(user_id,gold,badge) SELECT ('00000000-0000-0000-0000-00000000000'||i)::uuid,0,0
    FROM generate_series(2,3)i;
INSERT INTO user_card(id,user_id,player_card_id,is_locked,is_favorite)
    SELECT i,'00000000-0000-0000-0000-000000000002',5000000001,true,false FROM generate_series(21,22)i;
BEGIN;
INSERT INTO ad(id,user_id,state_id,begin_at,end_at,is_anonymous)
    SELECT i,'00000000-0000-0000-0000-000000000002',2,now(),now()+interval '1 hour',false FROM generate_series(1,2)i;
INSERT INTO ad_auction SELECT id,5,90,NULL,false FROM ad;
INSERT INTO to_sell SELECT id,id+20 FROM ad;
COMMIT;

ALTER TABLE expansion ADD name text DEFAULT 'test', ADD created_at timestamp DEFAULT now();
ALTER TABLE player_variant ADD nickname text, ADD description text, ADD player_id bigint DEFAULT 1,
    ADD position_id bigint DEFAULT 1, ADD second_position_id bigint, ADD energy smallint DEFAULT 1,
    ADD endurance smallint DEFAULT 1, ADD recovery smallint DEFAULT 1, ADD fight smallint DEFAULT 1,
    ADD combativeness smallint DEFAULT 1, ADD ardor smallint DEFAULT 1;
CREATE TABLE player(id bigint PRIMARY KEY,name text,element_id bigint);
INSERT INTO player VALUES(1,'Test',1);
CREATE TABLE player_technique(player_id bigint,technique_id bigint);
CREATE TABLE playercard_technique(card_id bigint,technique_id bigint);
INSERT INTO player_technique VALUES(1,1);
CREATE TABLE technique_mastery(id bigint PRIMARY KEY, step_one int,step_two int);
INSERT INTO technique_mastery VALUES(1,50,100);
INSERT INTO technique_card VALUES(1,'test',true,1,1,1);
CREATE TABLE inventory_technique(user_id uuid,card_id bigint,quantity_obtained int,quantity_held int,obtained_at timestamp);
INSERT INTO inventory_technique VALUES('00000000-0000-0000-0000-000000000001',1,2,2,now());
UPDATE player_card SET is_available=true WHERE id=5000000001;
UPDATE user_card SET is_upgraded=true WHERE id IN (10,11);
ALTER TABLE pitch_coordinates ADD x smallint DEFAULT 1,ADD y smallint DEFAULT 1,ADD type_id bigint DEFAULT 1,
    ADD zone_id bigint DEFAULT 1,ADD is_editable boolean DEFAULT true;
CREATE TYPE coordinates_type_enum AS ENUM ('Player','Goalkeeper','Substitute');
CREATE TABLE coordinates_type(id bigint PRIMARY KEY,label coordinates_type_enum);
INSERT INTO coordinates_type VALUES(1,'Player');
CREATE TABLE pitch_zone(id bigint PRIMARY KEY,label text);
INSERT INTO pitch_zone VALUES(1,'Attaque');
CREATE TABLE "position"(id bigint PRIMARY KEY,label text,pitch_zone_id bigint);
INSERT INTO "position" VALUES(1,'ATT',1);
ALTER TABLE lineup ALTER COLUMN id RESTART WITH 10;
