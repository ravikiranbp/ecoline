package com.store.audit;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditWriter {
    private final JdbcTemplate jdbc;

    public AuditWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void staffBootstrapped(UUID userId, String email, String displayName) {
        jdbc.update("""
                insert into audit_logs
                    (id, action, entity_type, entity_id, after_state)
                values (?, 'STAFF_BOOTSTRAPPED', 'USER', ?,
                    jsonb_build_object('email', cast(? as text), 'displayName', cast(? as text),
                        'roles', jsonb_build_array('ADMIN')))
                """, UUID.randomUUID(), userId, email, displayName);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void staffCreated(UUID actorId, UUID userId, String email, String displayName, String roles) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, after_state)
                values (?, ?, 'ADMIN', 'STAFF_CREATED', 'USER', ?,
                    jsonb_build_object('email', cast(? as text), 'displayName', cast(? as text),
                        'roles', to_jsonb(string_to_array(cast(? as text), ','))))
                """, UUID.randomUUID(), actorId, userId, email, displayName, roles);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void staffUpdated(UUID actorId, UUID userId, String before, String after, boolean passwordChanged) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, 'ADMIN', 'STAFF_UPDATED', 'USER', ?, cast(? as jsonb),
                    cast(? as jsonb) || jsonb_build_object('passwordChanged', ?))
                """, UUID.randomUUID(), actorId, userId, before, after, passwordChanged);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void inventoryAdjusted(UUID actorId, String role, UUID productId,
                                  long beforeOnHand, long afterOnHand, long reserved, String reason) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, 'INVENTORY_ADJUSTED', 'PRODUCT', ?,
                    jsonb_build_object('onHand', ?, 'reserved', ?),
                    jsonb_build_object('onHand', ?, 'reserved', ?, 'reason', cast(? as text)))
                """, UUID.randomUUID(), actorId, role, productId, beforeOnHand, reserved,
                afterOnHand, reserved, reason);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void orderStockChanged(UUID actorId, String role, UUID orderId, UUID productId, String action,
                                  long beforeOnHand, long beforeReserved, long afterOnHand, long afterReserved) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, ?, 'PRODUCT', ?,
                    jsonb_build_object('onHand', ?, 'reserved', ?),
                    jsonb_build_object('onHand', ?, 'reserved', ?, 'orderId', cast(? as text)))
                """, UUID.randomUUID(), actorId, role, action, productId, beforeOnHand, beforeReserved,
                afterOnHand, afterReserved, orderId.toString());
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void orderChanged(UUID actorId, String role, UUID orderId, String action, String before, String after) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, ?, 'ORDER', ?,
                    jsonb_build_object('status', cast(? as text)),
                    jsonb_build_object('status', cast(? as text)))
                """, UUID.randomUUID(), actorId, role, action, orderId, before, after);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void orderAssignment(UUID actorId, String role, UUID orderId, UUID before, UUID after) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, 'ORDER_ASSIGNED', 'ORDER', ?,
                    jsonb_build_object('assignedUserId', cast(? as text)),
                    jsonb_build_object('assignedUserId', cast(? as text)))
                """, UUID.randomUUID(), actorId, role, orderId,
                before == null ? null : before.toString(), after == null ? null : after.toString());
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void reviewModerated(UUID actorId, String role, UUID reviewId, UUID productId, String decision) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, 'REVIEW_MODERATED', 'PRODUCT_REVIEW', ?,
                    jsonb_build_object('status', 'PENDING'),
                    jsonb_build_object('status', cast(? as text), 'productId', cast(? as text)))
                """, UUID.randomUUID(), actorId, role, reviewId, decision, productId.toString());
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void inventorySynced(UUID productId, String source, long beforeOnHand, long afterOnHand, long reserved,
                                java.math.BigDecimal externalQty) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, null, null, 'INVENTORY_EXTERNAL_SYNC', 'PRODUCT', ?,
                    jsonb_build_object('onHand', ?, 'reserved', ?),
                    jsonb_build_object('onHand', ?, 'reserved', ?, 'source', cast(? as text), 'externalQty', ?::numeric))
                """, UUID.randomUUID(), productId, beforeOnHand, reserved, afterOnHand, reserved, source, externalQty);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void discountChanged(UUID actorId, String role, UUID discountId, String action, String before, String after) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, ?, 'PRICE_DISCOUNT', ?, cast(? as jsonb), cast(? as jsonb))
                """, UUID.randomUUID(), actorId, role, action, discountId, before, after);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void inventoryThresholdChanged(UUID actorId, String role, UUID productId, Integer before, Integer after) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, 'INVENTORY_LOW_STOCK_LEVEL_CHANGED', 'PRODUCT', ?,
                    jsonb_build_object('lowStockThreshold', ?::integer), jsonb_build_object('lowStockThreshold', ?::integer))
                """, UUID.randomUUID(), actorId, role, productId, before, after);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void inventoryBufferChanged(UUID actorId, String role, UUID productId, long before, long after) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, 'INVENTORY_BUFFER_CHANGED', 'PRODUCT', ?,
                    jsonb_build_object('onlineBuffer', ?), jsonb_build_object('onlineBuffer', ?))
                """, UUID.randomUUID(), actorId, role, productId, before, after);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void notificationCancelled(UUID actorId, String role, UUID notificationId, String before, String reason) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, ?, 'NOTIFICATION_CANCELLED', 'NOTIFICATION', ?,
                    jsonb_build_object('status', cast(? as text)),
                    jsonb_build_object('status', 'CANCELLED', 'reason', cast(? as text)))
                """, UUID.randomUUID(), actorId, role, notificationId, before, reason);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void managerSyncRequeued(UUID actorId, UUID outboxId, String before, String reason) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, 'ADMIN', 'MANAGER_SYNC_REQUEUED', 'MANAGER_SYNC_OUTBOX', ?,
                    jsonb_build_object('status', cast(? as text)),
                    jsonb_build_object('status', 'PENDING', 'reason', cast(? as text)))
                """, UUID.randomUUID(), actorId, outboxId, before, reason);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void managerMappingChanged(UUID actorId, UUID productId, String sku,
                                      UUID before, UUID after, String reason) {
        jdbc.update("""
                insert into audit_logs
                    (id, actor_user_id, actor_role, action, entity_type, entity_id, before_state, after_state)
                values (?, ?, 'ADMIN', 'MANAGER_ITEM_MAPPING_CHANGED', 'PRODUCT', ?,
                    jsonb_build_object('managerItemKey', cast(? as text)),
                    jsonb_build_object('sku', cast(? as text), 'managerItemKey', cast(? as text),
                        'reason', cast(? as text)))
                """, UUID.randomUUID(), actorId, productId, before == null ? null : before.toString(),
                sku, after == null ? null : after.toString(), reason);
    }
}
