package com.aitest.platform.testcase.repository;

import com.aitest.platform.testcase.entity.TestCaseTask;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TestCaseTaskRepository extends JpaRepository<TestCaseTask, Long> {

    Page<TestCaseTask> findAllByOrderByIdDesc(Pageable pageable);
}
