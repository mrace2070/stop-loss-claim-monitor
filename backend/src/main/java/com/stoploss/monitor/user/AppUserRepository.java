package com.stoploss.monitor.user;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    Optional<AppUser> findByEmail(String email);

    @Query(value = "SELECT group_id FROM user_group_access WHERE user_id = :userId", nativeQuery = true)
    List<Long> findAccessibleGroupIds(@Param("userId") Long userId);
}
