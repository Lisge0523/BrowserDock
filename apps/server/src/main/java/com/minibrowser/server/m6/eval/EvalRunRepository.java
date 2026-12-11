package com.minibrowser.server.m6.eval;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EvalRunRepository extends JpaRepository<EvalRunEntity, String> {

    List<EvalRunEntity> findByProjectIdOrderByCreatedAtDesc(String projectId);
}
