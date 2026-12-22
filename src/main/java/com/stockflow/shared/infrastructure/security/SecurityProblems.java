package com.stockflow.shared.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/** Erros do filtro são Problem Details genéricos; detalhes do token não são retornados. */
final class SecurityProblems {
    private SecurityProblems() {}
    static void write(HttpServletRequest request,HttpServletResponse response,int status,String code,String title) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control","no-store");
        if(status==401) response.setHeader("WWW-Authenticate","Bearer");
        if(status==429) response.setHeader("Retry-After","300");
        var requestId=request.getAttribute(RequestSecurityFilter.REQUEST_ID);
        // Os campos vêm exclusivamente de constantes internas e UUID gerado pelo servidor.
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\""+title+"\",\"status\":"+status+
                ",\"code\":\""+code+"\",\"requestId\":\""+(requestId==null?"unavailable":requestId)+"\"}");
    }
}
