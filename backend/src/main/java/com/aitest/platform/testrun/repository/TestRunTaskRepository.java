package com.aitest.platform.testrun.repository;

import com.aitest.platform.testrun.entity.TestRunTask;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TestRunTaskRepository extends JpaRepository<TestRunTask, Long> {

    Page<TestRunTask> findAllByOrderByIdDesc(Pageable pageable);
}
