package com.minibrowser.server.m6.eval;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
class EvalRepositoryTest {

    @Autowired
    private EvalRunRepository runs;

    @Autowired
    private EvalTaskRepository tasks;

    @Autowired
    private EvalResultRepository results;

    @Test
    void saveRunTaskAndResult() {
        EvalRunEntity run = new EvalRunEntity();
        run.setId("run_test");
        run.setProjectId("proj_1");
        run.setTasksetVersion("taskset_v1");
        run.setSubsetId("subset_1");
        run.setModelVersion("model_v1");
        run.setPromptVersion("prompt_v1");
        run.setMode("dev");
        run.setTotalTasks(1);
        runs.saveAndFlush(run);

        assertThat(runs.findByProjectIdOrderByCreatedAtDesc("proj_1")).hasSize(1);

        EvalTaskEntity task = new EvalTaskEntity();
        task.setId("task_test");
        task.setRunId("run_test");
        task.setTaskId("miniwob.click-button");
        tasks.saveAndFlush(task);

        EvalResultEntity result = new EvalResultEntity();
        result.setId("res_test");
        result.setTaskPk("task_test");
        result.setRunId("run_test");
        result.setOutcome("SUCCESS");
        result.setCachedTokens(100);
        result.setCost(new BigDecimal("0.0012"));
        results.saveAndFlush(result);

        assertThat(tasks.findByRunIdOrderByTaskIdAsc("run_test")).hasSize(1);
        assertThat(results.findByRunId("run_test")).hasSize(1);
        assertThat(results.findByRunId("run_test").get(0).getCachedTokens()).isEqualTo(100);
    }
}
