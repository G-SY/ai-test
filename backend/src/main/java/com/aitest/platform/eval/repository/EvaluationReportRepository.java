package com.aitest.platform.eval.repository;

import com.aitest.platform.eval.entity.EvaluationReport;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EvaluationReportRepository extends JpaRepository<EvaluationReport, Long> {

    List<EvaluationReport> findByTaskIdOrderByIdAsc(Long taskId);

    void deleteByTaskId(Long taskId);
}
