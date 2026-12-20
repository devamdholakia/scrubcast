-- Cuts a copy of the archive back to what was known at :'freeze', so eval answers never change
-- Run with psql -v freeze=2026-12-18T20:00:00Z

DELETE FROM scrub_event WHERE detected_at > :'freeze';
DELETE FROM forecast_insight;
DELETE FROM weather_forecast WHERE archived_at > :'freeze' OR issued_at > :'freeze';
DELETE FROM launch_snapshot WHERE polled_at > :'freeze';
DELETE FROM launch l WHERE NOT EXISTS (SELECT 1 FROM launch_snapshot s WHERE s.launch_id = l.id);
DELETE FROM launch_attempt WHERE at > :'freeze';

-- Not read by the agent
TRUNCATE weather_obs, shedlock, llm_call, doc_chunk;

-- The agent reads two fields of the raw LL2 JSON, the rest would only make the file bigger
UPDATE launch_snapshot SET raw_json = jsonb_build_object(
    'pad', jsonb_build_object('location', jsonb_build_object('name', raw_json #> '{pad,location,name}')),
    'mission', jsonb_build_object('description', raw_json #> '{mission,description}'));
