package com.aitest.platform.eval.repository;

import com.aitest.platform.eval.entity.EvaluationTask;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EvaluationTaskRepository extends JpaRepository<EvaluationTask, Long> {

    Page<EvaluationTask> findAllByOrderByIdDesc(Pageable pageable);
}
