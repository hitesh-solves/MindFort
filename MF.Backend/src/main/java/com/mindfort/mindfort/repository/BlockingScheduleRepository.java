package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.BlockingSchedule;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface BlockingScheduleRepository extends JpaRepository<BlockingSchedule, String> {
    List<BlockingSchedule> findByUserIdOrderByCreatedAtAsc(String userId);
    Optional<BlockingSchedule> findByIdAndUserId(String id, String userId);
    void deleteByUserId(String userId);
}
