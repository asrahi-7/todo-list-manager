package com.nova.todomanager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A coloured label a user can attach to tasks (e.g. "Urgent" in red).
 * Tags belong to one owner; the same owner cannot create two tags
 * with the same name (database unique constraint on owner + name).
 */
@Entity
@Table(name = "tags",
        uniqueConstraints = @UniqueConstraint(name = "uq_tag_owner_name",
                columnNames = {"owner_id", "name"}))
public class Tag extends BaseEntity {

    @Column(nullable = false, length = 40)
    private String name;

    /** Hex colour like "#e53935" used by the front end. */
    @Column(nullable = false, length = 7)
    private String color = "#2563eb";

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private AppUser owner;

    public Tag() {
    }

    public Tag(String name, String color, AppUser owner) {
        this.name = name == null ? null : name.trim();
        this.color = isValidColor(color) ? color : "#2563eb";
        this.owner = owner;
    }

    /** Accepts "#RRGGBB" hex colours only. */
    public static boolean isValidColor(String color) {
        return color != null && color.matches("#[0-9a-fA-F]{6}");
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name == null ? null : name.trim();
    }

    public String getColor() {
        return color;
    }

    public void setColor(String color) {
        this.color = isValidColor(color) ? color : "#2563eb";
    }

    public AppUser getOwner() {
        return owner;
    }

    public void setOwner(AppUser owner) {
        this.owner = owner;
    }
}
