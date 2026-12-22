package com.stockflow.identity.application;

import com.stockflow.identity.domain.IdentityData.*;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Porta de persistência; o domínio não depende de JDBC nem de detalhes do PostgreSQL. */
public interface IdentityRepository {
    Optional<Account> account(String email);
    boolean insertAccount(UUID id, String email, String hash);
    boolean insertCompany(Company company);
    Optional<Company> company(UUID companyId);
    boolean lockCompany(UUID companyId);
    void updateCompany(Company company);
    Optional<IdentityPrincipal> activeIdentity(UUID companyId, UUID userId);
    Optional<Membership> membership(UUID companyId, UUID userId);
    void insertMembership(UUID companyId, UUID userId, Role role);
    void updateMembership(UUID companyId, UUID userId, Role role, boolean active);
    long activeOwners(UUID companyId);
    Page<Membership> memberships(UUID companyId, int page, int size);

    void insertInvitation(Invitation invitation, String digest);
    Optional<Invitation> invitation(String digest);
    void useInvitation(UUID companyId, UUID id, Instant now);
    void cancelPendingInvitations(UUID companyId, String email, Instant now);

    void insertSession(Session session, String digest);
    Optional<Session> session(String digest);
    void rotateSession(UUID companyId, UUID sessionId, Instant now);
    void revokeFamily(UUID companyId, UUID familyId, Instant now);
    void revokeMembershipSessions(UUID companyId, UUID userId, Instant now);

    void audit(UUID companyId, String actorType, UUID actorId, String action,
               String resourceType, UUID resourceId, String requestId, Instant now);
    Page<AuditEvent> audits(UUID companyId, int page, int size, Instant from, Instant to, String action);
}
