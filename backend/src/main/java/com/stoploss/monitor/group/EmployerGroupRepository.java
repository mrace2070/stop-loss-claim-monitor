package com.stoploss.monitor.group;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EmployerGroupRepository extends JpaRepository<EmployerGroup, Long> {
    List<EmployerGroup> findAllByOrderByExternalIdAsc();
}
