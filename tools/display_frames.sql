-- FrameTimeline app slices end when the app finishes work. Join each submitted
-- frame to SurfaceFlinger to measure when its display frame actually ended.
-- Scope the series to the activity so the wave surface cannot add extra frames.
-- For an isolated trial, set p.name below to 'dev.mako.vita.code.trial'.
-- Macrobenchmark can spend tens of seconds waiting for trace producers to start.
-- Limit it to the measured gestures. A standalone trace uses the entire recording.
WITH gestures AS (
    SELECT s.id, s.ts AS first_ns, s.ts + s.dur AS end_ns
    FROM slice s JOIN thread_track tr ON tr.id = s.track_id
    JOIN thread t USING (utid) JOIN process p USING (upid)
    WHERE s.name = 'measureBlock' AND p.name = 'dev.mako.vita.code.benchmark' AND s.dur > 0
), activity AS (
    SELECT g.id AS block, a.display_frame_token AS token, a.present_type AS kind
    FROM actual_frame_timeline_slice a JOIN process p USING (upid)
    LEFT JOIN gestures g ON a.ts >= g.first_ns AND a.ts < g.end_ns
    WHERE p.name = 'dev.mako.vita.code'
      AND (g.id IS NOT NULL OR NOT EXISTS (SELECT 1 FROM gestures))
      AND (a.layer_name GLOB '*dev.mako.vita.code.MainActivity*'
           OR a.layer_name GLOB '*dev.mako.vita.code.trial.Launcher*')
      AND a.dur > 0
), display AS (
    SELECT display_frame_token AS token, MAX(ts + dur) AS presented
    FROM actual_frame_timeline_slice
    WHERE surface_frame_token IS NULL AND dur > 0 AND present_type != 'Dropped Frame'
    GROUP BY display_frame_token
), visible AS (
    SELECT DISTINCT block, presented
    FROM activity JOIN display USING (token)
    WHERE kind != 'Dropped Frame'
), intervals AS (
    SELECT (presented - LAG(presented) OVER (PARTITION BY block ORDER BY presented)) / 1e6 AS ms
    FROM visible
)
SELECT (SELECT COUNT(*) FROM activity) AS activity_frames,
       (SELECT COUNT(*) FROM activity WHERE kind = 'Dropped Frame') AS dropped,
       (SELECT COUNT(*) FROM activity LEFT JOIN display USING (token)
        WHERE kind != 'Dropped Frame' AND presented IS NULL) AS unmatched,
       COUNT(ms) AS intervals,
       COUNT(CASE WHEN ms BETWEEN 6 AND 11 THEN 1 END) AS around_120_hz,
       COUNT(CASE WHEN ms > 11 AND ms <= 20 THEN 1 END) AS over_11_to_20_ms,
       COUNT(CASE WHEN ms > 20 THEN 1 END) AS over_20_ms,
       ROUND(MAX(ms), 2) AS longest_ms
FROM intervals;
