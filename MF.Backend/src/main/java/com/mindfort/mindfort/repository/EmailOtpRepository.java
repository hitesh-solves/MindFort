package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.EmailOtp;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface EmailOtpRepository extends JpaRepository<EmailOtp, String> {
    Optional<EmailOtp> findByEmail(String email);
    Optional<EmailOtp> findByEmailIgnoreCase(String email);
    void deleteByEmail(String email);
    void deleteByEmailIgnoreCase(String email);
}
