package com.portfolio.dispatch.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.locationtech.jts.geom.Point;

import java.util.UUID;

/** A candidate delivery destination (real store seeded from OSM). */
@Entity
@Table(name = "delivery_point")
public class DeliveryPoint {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String name;

    private String address;
    private String category;

    @Column(columnDefinition = "geometry(Point,4326)", nullable = false)
    private Point location;

    private String source;

    protected DeliveryPoint() {
        // JPA
    }

    public DeliveryPoint(String name, String category, Point location, String source) {
        this.name = name;
        this.category = category;
        this.location = location;
        this.source = source;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getAddress() { return address; }
    public String getCategory() { return category; }
    public Point getLocation() { return location; }
    public String getSource() { return source; }
}
