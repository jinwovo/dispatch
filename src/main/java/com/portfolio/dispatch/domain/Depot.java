package com.portfolio.dispatch.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.locationtech.jts.geom.Point;

import java.util.UUID;

/** Where vehicles start/end their routes. */
@Entity
@Table(name = "depot")
public class Depot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "geometry(Point,4326)", nullable = false)
    private Point location;

    protected Depot() {
        // JPA
    }

    public Depot(String name, Point location) {
        this.name = name;
        this.location = location;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public Point getLocation() { return location; }
}
