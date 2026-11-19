package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.UserPreferences;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserPreferencesRepository extends JpaRepository<UserPreferences, String> {
    void deleteByUserId(String userId);
}
