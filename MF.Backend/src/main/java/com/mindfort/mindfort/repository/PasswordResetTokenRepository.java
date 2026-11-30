package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.PasswordResetToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, String> {
    Optional<PasswordResetToken> findByEmail(String email);
    Optional<PasswordResetToken> findByEmailIgnoreCase(String email);
    void deleteByEmail(String email);
    void deleteByEmailIgnoreCase(String email);
}
