-- PostgreSQL / psql。只读。默认 public，必须指定 run_id。仅输出计数，不输出页面和访问凭据。
\set ON_ERROR_STOP on
\if :{?schema}
\else
  \set schema public
\endif
BEGIN READ ONLY;
SET LOCAL search_path TO :"schema";
WITH target AS (
  SELECT id, status, steps_used, error_code FROM agent_run WHERE id = :'run_id'
), shots AS (
  SELECT seq, step, screenshot_key,
         coalesce(nullif(payload, '')::jsonb ->> 'captureReason' = 'decision', false) AS decision
  FROM agent_run_event
  WHERE run_id = :'run_id' AND type = 'artifact.screenshot'
), artifacts AS (
  SELECT seq, step, artifact_key, is_evidence, content_path FROM agent_run_artifact
  WHERE run_id = :'run_id' AND kind = 'SCREENSHOT'
), pairs AS (
  SELECT s.seq AS event_seq, a.seq AS artifact_seq, s.step, s.screenshot_key, s.decision,
         s.step = a.step AND s.screenshot_key = a.artifact_key AND a.is_evidence
         AND a.artifact_key LIKE 'snap-%'
         AND a.content_path = '/api/runs/' || :'run_id' || '/artifacts/content?seq=' || a.seq AS matched
  FROM shots s FULL JOIN artifacts a USING (seq)
), counts AS (
  SELECT count(event_seq) AS events, count(artifact_seq) AS artifacts,
         count(*) FILTER (WHERE matched IS NOT TRUE) AS mismatches,
         -- 决策期间拍摄的额外帧也要校验配对、唯一性与步号，但不得抵消缺失的动作帧。
         count(DISTINCT step) FILTER (WHERE matched AND NOT decision) AS covered_steps,
         count(DISTINCT screenshot_key) AS distinct_keys,
         count(*) FILTER (WHERE NOT decision) AS regular_frames,
         min(step) FILTER (WHERE NOT decision) AS first_step,
         max(step) FILTER (WHERE NOT decision) AS last_step,
         min(step) AS min_step, max(step) AS max_step,
         count(*) FILTER (WHERE NOT decision AND step = (SELECT steps_used FROM target)) AS last_frames
  FROM pairs
)
SELECT t.id, t.status, t.steps_used, c.events, c.artifacts, c.mismatches, c.covered_steps,
       CASE WHEN t.id IS NULL THEN 'RUN_NOT_FOUND'
            WHEN c.mismatches > 0 THEN 'PAIR_MISMATCH'
            WHEN c.events = 0 THEN 'NO_FRAME'
            WHEN c.distinct_keys <> c.events THEN 'CHECK_STEPS'
            WHEN c.min_step < 0 OR c.max_step > t.steps_used THEN 'CHECK_STEPS'
            -- 零动作结束时，允许复用第 0 步决策截图，最多另有一张终态帧。
            WHEN t.steps_used = 0 AND c.regular_frames <= 1 THEN 'MATCHED'
            WHEN t.steps_used = 0 OR c.regular_frames = 0 THEN 'CHECK_STEPS'
            -- 正常动作必须覆盖完整的 1..N，不能靠额外帧抵消缺步。
            WHEN c.first_step <> 1 OR c.last_step <> t.steps_used
                 OR c.covered_steps <> t.steps_used THEN 'CHECK_STEPS'
            WHEN c.regular_frames = c.covered_steps THEN 'MATCHED'
            -- 对应 RunExecutor.captureTerminal，只有特定失败终态可在末步多留一张不同的图。
            WHEN t.status = 'FAILED' AND t.error_code IN
                 ('LOGIN_REQUIRED', 'MODEL_ERROR', 'MODEL_THROTTLED', 'LIMIT_BUDGET', 'MODEL_OUTPUT_INVALID')
                 AND c.regular_frames = c.covered_steps + 1 AND c.last_frames = 2 THEN 'MATCHED'
            ELSE 'CHECK_STEPS' END AS evidence
FROM counts c LEFT JOIN target t ON true;

SELECT run_id, profile_version, step_index, result FROM profile_observation
WHERE run_id = :'run_id' ORDER BY step_index;
COMMIT;
