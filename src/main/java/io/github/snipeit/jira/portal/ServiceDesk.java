package io.github.snipeit.jira.portal;

import com.atlassian.jira.component.ComponentAccessor;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.servicedesk.api.ServiceDeskService;
import com.atlassian.servicedesk.api.customer.CustomerContextService;
import com.atlassian.servicedesk.api.portal.PortalService;
import com.atlassian.servicedesk.api.requesttype.RequestType;
import com.atlassian.servicedesk.api.requesttype.RequestTypeService;
import com.atlassian.servicedesk.api.util.paging.PagedResponse;
import com.atlassian.servicedesk.api.util.paging.SimplePagedRequest;
import io.github.snipeit.jira.ApiException;
import jakarta.inject.Named;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Jira Service Management is optional, so its services are looked up per call instead of injected.
 * Without it the lookups fail with a LinkageError.
 */
@Named
public class ServiceDesk {
    private static final Logger log = LoggerFactory.getLogger(ServiceDesk.class);

    public record PortalRequestType(int id, String name) {
    }

    /** Project behind a request form, if the user may raise that request. */
    public long projectOf(ApplicationUser user, int portalId, int requestTypeId) {
        try {
            // Service Management grants people their customer permissions only inside this context.
            return service(CustomerContextService.class).runInCustomerContext(() -> {
                var desk = service(ServiceDeskService.class)
                        .getServiceDeskForPortal(user, service(PortalService.class).getPortalForId(user, portalId));
                var types = service(RequestTypeService.class);
                var query = types.newQueryBuilder().serviceDesk(desk.getId()).requestType(requestTypeId).isValid(true).build();
                if (types.getRequestTypes(user, query).getResults().isEmpty()) throw unavailable();
                return desk.getProjectId();
            });
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            log.debug("Portal {} request type {} is unavailable", portalId, requestTypeId, e);
            throw unavailable();
        }
    }

    /** Request types of a project; empty when it is not a service project. */
    public List<PortalRequestType> requestTypes(ApplicationUser user, Project project) {
        List<PortalRequestType> result = new ArrayList<>();
        try {
            var desk = service(ServiceDeskService.class).getServiceDeskForProject(user, project);
            var types = service(RequestTypeService.class);
            PagedResponse<RequestType> page;
            do {
                page = types.getRequestTypes(user, types.newQueryBuilder().serviceDesk(desk.getId()).isValid(true)
                        .pagedRequest(new SimplePagedRequest(result.size(), 50)).build());
                page.getResults().forEach(type -> result.add(new PortalRequestType(type.getId(), type.getName())));
            } while (page.hasNextPage() && !page.getResults().isEmpty());
        } catch (RuntimeException | LinkageError e) {
            log.debug("No request types for project {}", project.getKey(), e);
        }
        return result;
    }

    private static <T> T service(Class<T> type) {
        T service = ComponentAccessor.getOSGiComponentInstanceOfType(type);
        if (service == null) throw unavailable();
        return service;
    }

    private static ApiException unavailable() {
        return ApiException.notFound("This service request is unavailable");
    }
}
