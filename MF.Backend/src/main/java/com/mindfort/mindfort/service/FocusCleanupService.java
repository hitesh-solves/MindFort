package com.mindfort.mindfort.service;

import com.mindfort.mindfort.entity.FocusSession;
import com.mindfort.mindfort.repository.FocusSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Flips expired focus rows inactive so device rule snapshots stay accurate. */
@Service
public class FocusCleanupService {

    private static final Logger log = LoggerFactory.getLogger(FocusCleanupService.class);

    private final FocusSessionRepository focusRepo;

    public FocusCleanupService(FocusSessionRepository focusRepo) {
        this.focusRepo = focusRepo;
    }

    @Scheduled(fixedDelayString = "${mindfort.focus.cleanup-interval-ms:60000}")
    @Transactional
    public int expireCompletedSessions() {
        List<FocusSession> expired = focusRepo.findByActiveTrueAndEndTimeLessThan(System.currentTimeMillis());
        for (FocusSession session : expired) {
            session.setActive(false);
        }
        if (!expired.isEmpty()) {
            focusRepo.saveAll(expired);
            log.info("[MindFort] Marked {} expired focus session(s) inactive.", expired.size());
        }
        return expired.size();
    }
}
