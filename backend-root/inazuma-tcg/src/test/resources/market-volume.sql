BEGIN;
INSERT INTO ad(id,user_id,state_id,begin_at,end_at,decision_at,is_anonymous)
SELECT i,md5(i::text)::uuid,1+i%3,now()+i*interval '1 minute',now()+i*interval '1 minute'+interval '1 hour',
    CASE WHEN i%3=2 THEN now()+i*interval '1 minute'+interval '2 hours' END,false FROM generate_series(1,12000)i;
INSERT INTO ad_trade SELECT id FROM ad WHERE id<=6000;
INSERT INTO ad_auction SELECT id,id,id FROM ad WHERE id>6000;
COMMIT;
INSERT INTO user_card(id,user_id,player_card_id,is_favorite,is_locked)
    SELECT id+100,user_id,5000000001,false,false FROM ad;
INSERT INTO to_sell SELECT id,id+100 FROM ad WHERE id>6000;
INSERT INTO trade_offer(id,ad_id,user_id,state_id,is_anonymous)
    SELECT id,id,md5((id+1)::text)::uuid,1,false FROM ad WHERE id<=6000;
INSERT INTO to_form SELECT id,id+100 FROM trade_offer;
INSERT INTO bid(auction_id,user_id,amount,is_anonymous)
    SELECT id,md5((id+1)::text)::uuid,id,false FROM ad WHERE id>6000;
INSERT INTO favorite_ad SELECT md5((id+1)::text)::uuid,id FROM ad;
INSERT INTO market_notification(event_id,user_id,type_id,payload,created_at)
    SELECT user_id,user_id,1,'{}',begin_at FROM ad;
INSERT INTO market_command SELECT user_id,user_id,'hash','{}',end_at FROM ad;
ANALYZE;
