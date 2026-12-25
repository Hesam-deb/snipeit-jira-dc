package io.github.snipeit.jira.web;

import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.websudo.WebSudoManager;
import com.atlassian.sal.api.websudo.WebSudoSessionException;
import com.atlassian.webresource.api.assembler.PageBuilderService;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Serves the empty shells of the administration and search pages; JavaScript fills them through REST. */
public class PageServlet extends HttpServlet {
    private static final String PAGE = """
            <!DOCTYPE html>
            <html><head><title>%1$s</title><meta name="decorator" content="%2$s"></head>
            <body><section class="snipeit-page"><h1>%1$s</h1><div id="%3$s">Loading…</div></section></body></html>
            """;

    private final JiraAuthenticationContext authentication;
    private final GlobalPermissionManager permissions;
    private final WebSudoManager webSudo;
    private final PageBuilderService pageBuilder;

    @Inject
    public PageServlet(@ComponentImport JiraAuthenticationContext authentication, @ComponentImport GlobalPermissionManager permissions,
                       @ComponentImport WebSudoManager webSudo, @ComponentImport PageBuilderService pageBuilder) {
        this.authentication = authentication;
        this.permissions = permissions;
        this.webSudo = webSudo;
        this.pageBuilder = pageBuilder;
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String page = request.getRequestURI().substring(request.getContextPath().length());
        boolean admin = page.endsWith("/admin");
        ApplicationUser user = authentication.getLoggedInUser();
        if (user == null || admin && !permissions.hasPermission(GlobalPermissionKey.ADMINISTER, user)) {
            String query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
            response.sendRedirect(request.getContextPath() + "/login.jsp?permissionViolation=true&os_destination="
                    + URLEncoder.encode(page + query, StandardCharsets.UTF_8));
            return;
        }
        try {
            if (admin) webSudo.willExecuteWebSudoRequest(request);
        } catch (WebSudoSessionException e) {
            webSudo.enforceWebSudoProtection(request, response);
            return;
        }
        pageBuilder.assembler().resources()
                .requireWebResource("io.github.snipeit.snipeit-jira-dc:" + (admin ? "admin-page" : "search-page"));
        response.setContentType("text/html;charset=UTF-8");
        response.getWriter().write(admin
                ? PAGE.formatted("Snipe-IT", "atl.admin", "snipeit-admin")
                : PAGE.formatted("Snipe-IT asset search", "atl.general", "snipeit-search"));
    }
}
