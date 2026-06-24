package com.portfolio.dispatch.repository;

import com.portfolio.dispatch.domain.Depot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface DepotRepository extends JpaRepository<Depot, UUID> {
}
