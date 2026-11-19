package com.mindfort.mindfort.service;

import com.mindfort.mindfort.repository.UserSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class SessionCleanupService {

    private static final Logger log = LoggerFactory.getLogger(SessionCleanupService.class);

    private final UserSessionRepository sessionRepo;

    public SessionCleanupService(UserSessionRepository sessionRepo) {
        this.sessionRepo = sessionRepo;
    }

    @Scheduled(fixedDelayString = "${mindfort.session.cleanup-interval-ms:3600000}")
    @Transactional
    public long cleanupExpiredSessions() {
        long deleted = sessionRepo.deleteByExpiresAtBefore(Instant.now());
        if (deleted > 0) {
            log.info("[MindFort] Removed {} expired session(s).", deleted);
        }
        return deleted;
    }
}
