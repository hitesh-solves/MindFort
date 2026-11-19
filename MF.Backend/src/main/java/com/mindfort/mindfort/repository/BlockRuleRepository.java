package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.BlockRule;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface BlockRuleRepository extends JpaRepository<BlockRule, String> {
    List<BlockRule> findByUserIdOrderByCreatedAtDesc(String userId);
    List<BlockRule> findByUserIdAndListTypeAndItemTypeOrderByCreatedAtDesc(
            String userId, BlockRule.ListType listType, BlockRule.ItemType itemType);
    boolean existsByUserIdAndListTypeAndItemTypeAndRuleValueIgnoreCase(
            String userId, BlockRule.ListType listType, BlockRule.ItemType itemType, String ruleValue);
    void deleteByUserId(String userId);
}
