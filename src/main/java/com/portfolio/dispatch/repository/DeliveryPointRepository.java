package com.portfolio.dispatch.repository;

import com.portfolio.dispatch.domain.DeliveryPoint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface DeliveryPointRepository extends JpaRepository<DeliveryPoint, UUID> {

    /**
     * Nearest-N delivery points to a coordinate, using the GiST index via the
     * PostGIS KNN distance operator ({@code <->}). Showcases the spatial index.
     */
    @Query(value = """
            SELECT * FROM delivery_point
            ORDER BY location <-> ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)
            LIMIT :limit
            """, nativeQuery = true)
    List<DeliveryPoint> findNearest(@Param("lng") double lng,
                                    @Param("lat") double lat,
                                    @Param("limit") int limit);
}
