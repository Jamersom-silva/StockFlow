package com.stockflow.identity.application;

/** Erro de domínio previsível, sem valores enviados pelo cliente nem detalhes internos do banco. */
public final class IdentityFailure extends RuntimeException {
    private final int status;
    private final String code;

    public IdentityFailure(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }

    public static IdentityFailure invalidCredential() {
        return new IdentityFailure(401, "INVALID_CREDENTIALS", "Credenciais inválidas ou expiradas.");
    }
    public static IdentityFailure forbidden() {
        return new IdentityFailure(403, "FORBIDDEN", "Permissão insuficiente.");
    }
    public static IdentityFailure notFound() {
        return new IdentityFailure(404, "NOT_FOUND", "Recurso não encontrado.");
    }
    public static IdentityFailure conflict(String code, String message) {
        return new IdentityFailure(409, code, message);
    }
    public static IdentityFailure validation(String message) {
        return new IdentityFailure(422, "VALIDATION_ERROR", message);
    }
}
