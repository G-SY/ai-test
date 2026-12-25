package com.aitest.platform.modelconfig.repository;

import com.aitest.platform.modelconfig.entity.AiModelConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AiModelConfigRepository extends JpaRepository<AiModelConfig, Long> {

    Optional<AiModelConfig> findByFeatureCode(String featureCode);
}
