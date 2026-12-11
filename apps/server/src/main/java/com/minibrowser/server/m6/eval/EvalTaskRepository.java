package com.minibrowser.server.m6.eval;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EvalTaskRepository extends JpaRepository<EvalTaskEntity, String> {

    List<EvalTaskEntity> findByRunIdOrderByTaskIdAsc(String runId);
}
