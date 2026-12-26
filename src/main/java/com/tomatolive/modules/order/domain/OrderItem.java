package com.tomatolive.modules.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "menu_item_ref", nullable = false, length = 128)
    private String menuItemRef;

    @Column(name = "item_name", nullable = false, length = 200)
    private String itemName;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "line_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal lineTotal;

    @Column(name = "special_instructions", length = 500)
    private String specialInstructions;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "modifiers", nullable = false, columnDefinition = "jsonb")
    private String modifiers = "{}";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected OrderItem() {
    }

    public static OrderItem create(
            Order order,
            String menuItemRef,
            String itemName,
            int quantity,
            BigDecimal unitPrice,
            String specialInstructions,
            String modifiersJson) {
        OrderItem item = new OrderItem();
        item.order = order;
        item.menuItemRef = menuItemRef;
        item.itemName = itemName;
        item.quantity = quantity;
        item.unitPrice = unitPrice;
        item.lineTotal = unitPrice.multiply(BigDecimal.valueOf(quantity));
        item.specialInstructions = specialInstructions;
        item.modifiers = (modifiersJson == null || modifiersJson.isBlank()) ? "{}" : modifiersJson;
        return item;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public String getMenuItemRef() {
        return menuItemRef;
    }

    public String getItemName() {
        return itemName;
    }

    public int getQuantity() {
        return quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public BigDecimal getLineTotal() {
        return lineTotal;
    }

    public String getSpecialInstructions() {
        return specialInstructions;
    }

    public String getModifiers() {
        return modifiers;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
