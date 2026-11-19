package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.FriendInvitation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FriendInvitationRepository extends JpaRepository<FriendInvitation, String> {

    List<FriendInvitation> findByInviteeIdAndStatusOrderByCreatedAtDesc(String inviteeId, FriendInvitation.Status status);
    List<FriendInvitation> findByInviterIdAndStatusOrderByCreatedAtDesc(String inviterId, FriendInvitation.Status status);
    List<FriendInvitation> findByStatus(FriendInvitation.Status status);
    Optional<FriendInvitation> findByIdAndInviteeId(String id, String inviteeId);
    Optional<FriendInvitation> findByIdAndInviterId(String id, String inviterId);
    boolean existsByInviterIdAndInviteeIdAndStatusIn(String inviterId, String inviteeId, List<FriendInvitation.Status> statuses);
    void deleteByInviterIdOrInviteeId(String userId, String userId2);
}
