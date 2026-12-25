package com.aitest.platform.eval.repository;

import com.aitest.platform.eval.entity.EvaluationDomain;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EvaluationDomainRepository extends JpaRepository<EvaluationDomain, Long> {

    List<EvaluationDomain> findByTaskIdOrderByDomainIndexAsc(Long taskId);

    Optional<EvaluationDomain> findByTaskIdAndDomainId(Long taskId, String domainId);

    void deleteByTaskId(Long taskId);
}
