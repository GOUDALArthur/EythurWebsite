INSERT INTO user_data(user_id,gold,token,badge) VALUES ('00000000-0000-0000-0000-000000000001',5000000000,71,9);
INSERT INTO player_variant VALUES(1);
INSERT INTO expansion VALUES(1);
INSERT INTO technique VALUES(1);
INSERT INTO pitch_coordinates VALUES(1),(2);
INSERT INTO player_card(id,rarity_id,player_id,expansion_id,image_url) VALUES(5000000001,5,1,1,'test'),(2,NULL,1,1,'test');
INSERT INTO user_card(id,user_id,player_card_id,matches_played,is_favorite,is_locked,obtained_at,is_prismatic)
    SELECT i,'00000000-0000-0000-0000-000000000001',5000000001,8,false,i=14,'2026-02-01 01:00+01',i=10
    FROM generate_series(10,15) i;
INSERT INTO technique_learnt(user_card_id,technique_id,mastery_progress) VALUES(10,1,31),(11,1,11);
INSERT INTO lineup(id,title,is_valid,user_id)
    SELECT i,'Team '||i,true,'00000000-0000-0000-0000-000000000001' FROM generate_series(1,3) i;
INSERT INTO lineup_player VALUES(1,10,1),(2,10,1),(1,11,2),(2,11,2),(3,12,1);
INSERT INTO lineup_counter VALUES('00000000-0000-0000-0000-000000000001',3);
