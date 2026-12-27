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
  SELECT seq, step, screenshot_key FROM agent_run_event
  WHERE run_id = :'run_id' AND type = 'artifact.screenshot'
), artifacts AS (
  SELECT seq, step, artifact_key, is_evidence, content_path FROM agent_run_artifact
  WHERE run_id = :'run_id' AND kind = 'SCREENSHOT'
), pairs AS (
  SELECT s.seq AS event_seq, a.seq AS artifact_seq, s.step, s.screenshot_key,
         s.step = a.step AND s.screenshot_key = a.artifact_key AND a.is_evidence
         AND a.artifact_key LIKE 'snap-%'
         AND a.content_path = '/api/runs/' || :'run_id' || '/artifacts/content?seq=' || a.seq AS matched
  FROM shots s FULL JOIN artifacts a USING (seq)
), counts AS (
  SELECT count(event_seq) AS events, count(artifact_seq) AS artifacts,
         count(*) FILTER (WHERE matched IS NOT TRUE) AS mismatches,
         count(DISTINCT step) FILTER (WHERE matched) AS covered_steps,
         count(DISTINCT screenshot_key) AS distinct_keys,
         min(step) AS first_step, max(step) AS last_step,
         count(*) FILTER (WHERE step = (SELECT steps_used FROM target)) AS last_frames
  FROM pairs
)
SELECT t.id, t.status, t.steps_used, c.events, c.artifacts, c.mismatches, c.covered_steps,
       CASE WHEN t.id IS NULL THEN 'RUN_NOT_FOUND'
            WHEN c.mismatches > 0 THEN 'PAIR_MISMATCH'
            WHEN c.events = 0 THEN 'NO_FRAME'
            WHEN c.distinct_keys <> c.events THEN 'CHECK_STEPS'
            -- 首次决策前直接结束，尚未完成动作，只能有一张第 0 步证据。
            WHEN t.steps_used = 0 AND c.events = 1 AND c.first_step = 0 THEN 'MATCHED'
            -- 正常动作必须覆盖完整的 1..N，不能靠额外帧抵消缺步。
            WHEN c.first_step <> 1 OR c.last_step <> t.steps_used
                 OR c.covered_steps <> t.steps_used THEN 'CHECK_STEPS'
            WHEN c.events = c.covered_steps THEN 'MATCHED'
            -- 对应 RunExecutor.captureTerminal，只有特定失败终态可在末步多留一张不同的图。
            WHEN t.status = 'FAILED' AND t.error_code IN
                 ('LOGIN_REQUIRED', 'MODEL_ERROR', 'MODEL_THROTTLED', 'LIMIT_BUDGET', 'MODEL_OUTPUT_INVALID')
                 AND c.events = c.covered_steps + 1 AND c.last_frames = 2 THEN 'MATCHED'
            ELSE 'CHECK_STEPS' END AS evidence
FROM counts c LEFT JOIN target t ON true;

SELECT run_id, profile_version, step_index, result FROM profile_observation
WHERE run_id = :'run_id' ORDER BY step_index;
COMMIT;
