package com.aitest.platform.acceptance.repository;

import com.aitest.platform.acceptance.entity.AcceptanceTask;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AcceptanceTaskRepository extends JpaRepository<AcceptanceTask, Long> {

    Page<AcceptanceTask> findAllByOrderByIdDesc(Pageable pageable);
}
