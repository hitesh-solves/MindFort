package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.EmailInvitation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EmailInvitationRepository extends JpaRepository<EmailInvitation, String> {

    Optional<EmailInvitation> findByTokenHash(String tokenHash);
    List<EmailInvitation> findByInviterIdOrderByCreatedAtDesc(String inviterId);
    List<EmailInvitation> findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(String inviteeEmail);
    boolean existsByInviterIdAndInviteeEmailIgnoreCaseAndStatusIn(
            String inviterId, String inviteeEmail, List<EmailInvitation.Status> statuses);
    void deleteByInviterId(String inviterId);
}
