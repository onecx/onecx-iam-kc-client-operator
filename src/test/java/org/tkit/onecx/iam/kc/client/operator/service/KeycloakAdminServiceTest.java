package org.tkit.onecx.iam.kc.client.operator.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.ClientScopesResource;
import org.keycloak.admin.client.resource.ClientsResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.ClientScopeRepresentation;
import org.tkit.onecx.iam.kc.client.operator.ClientScopeConfig;
import org.tkit.onecx.iam.kc.client.operator.KCConfig;
import org.tkit.onecx.iam.kc.client.operator.KeycloakClient;
import org.tkit.onecx.iam.kc.client.operator.KeycloakClientSpec;
import org.tkit.onecx.iam.kc.client.operator.ProtocolMapperConfig;
import org.tkit.onecx.iam.kc.client.operator.config.KCClientConfig;
import org.tkit.onecx.iam.kc.client.operator.config.KCDefaultConfig;
import org.tkit.onecx.iam.kc.client.operator.models.ClientRepresentationMapper;
import org.tkit.onecx.iam.kc.client.operator.models.ExtClientRepresentation;

import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class KeycloakAdminServiceTest {

    private final KeycloakAdminService service = new KeycloakAdminService();
    private final Keycloak keycloak = mock(Keycloak.class);
    private final RealmResource realm = mock(RealmResource.class);
    private final ClientsResource clients = mock(ClientsResource.class);
    private final ClientScopesResource scopes = mock(ClientScopesResource.class);
    private final KCDefaultConfig defaults = mock(KCDefaultConfig.class);
    private final KCClientConfig clientConfig = mock(KCClientConfig.class);
    private final ClientRepresentationMapper mapper = mock(ClientRepresentationMapper.class);
    private final KCConfig config = new KCConfig();
    private final KeycloakClient resource = new KeycloakClient();

    @BeforeEach
    void setup() {
        service.keycloak = keycloak;
        service.kcClientConfig = clientConfig;
        service.mapper = mapper;
        config.setClientId("client");
        var spec = new KeycloakClientSpec();
        spec.setType(KeycloakAdminService.MACHINE_TYPE);
        spec.setRealm("test");
        spec.setKcConfig(config);
        resource.setSpec(spec);
        when(keycloak.realm("test")).thenReturn(realm);
        when(realm.clients()).thenReturn(clients);
        when(clients.findByClientId("client")).thenReturn(List.of());
        when(clientConfig.config()).thenReturn(Map.of(KeycloakAdminService.MACHINE_TYPE, defaults));
        when(defaults.attributes()).thenReturn(Map.of());
        when(defaults.defaultClientScopes()).thenReturn(Optional.of(List.of("fallback")));
        when(defaults.optionalClientScopes()).thenReturn(Optional.empty());
    }

    @Test
    void combinesNamesAndDefinitionsAndPreservesExistingScope() {
        var definition = scope("defined");
        var protocolMapper = new ProtocolMapperConfig();
        protocolMapper.setName("mapper");
        protocolMapper.setProtocol("custom-protocol");
        protocolMapper.setProtocolMapper("oidc-hardcoded-claim-mapper");
        protocolMapper.setConfig(Map.of("claim.name", "test"));
        definition.setProtocol("custom-protocol");
        definition.setProtocolMappers(List.of(protocolMapper));
        config.setDefaultClientScopes(List.of("existing"));
        config.setDefaultClientScopeDefinitions(List.of(definition));
        config.setOptionalClientScopeDefinitions(List.of());

        var existing = new ClientScopeRepresentation();
        existing.setName("existing");
        existing.setId("existing-id");
        var stored = new ArrayList<>(List.of(existing));
        when(realm.clientScopes()).thenReturn(scopes);
        when(scopes.findAll()).thenReturn(stored);
        when(scopes.create(any())).thenAnswer(invocation -> {
            ClientScopeRepresentation created = invocation.getArgument(0);
            created.setId("generated-id");
            stored.add(created);
            var response = mock(Response.class);
            when(response.getStatusInfo()).thenReturn(Response.Status.CREATED);
            when(response.getStatus()).thenReturn(201);
            return response;
        });
        var external = new ExtClientRepresentation();
        when(mapper.create(any())).thenReturn(external);
        var response = mock(Response.class);
        when(response.getStatus()).thenReturn(201);
        when(clients.create(external)).thenReturn(response);

        assertEquals(201, service.createClient(resource).getStatusCode());
        var created = stored.get(1);
        assertEquals("defined", created.getName());
        assertEquals("custom-protocol", created.getProtocol());
        assertEquals("custom-protocol", created.getProtocolMappers().get(0).getProtocol());
        assertEquals("test", created.getProtocolMappers().get(0).getConfig().get("claim.name"));
        var captor = org.mockito.ArgumentCaptor.forClass(ClientRepresentation.class);
        verify(mapper).create(captor.capture());
        assertEquals(List.of("existing", "defined"), captor.getValue().getDefaultClientScopes());
        assertTrue(captor.getValue().getOptionalClientScopes().isEmpty());
        verify(scopes, times(1)).create(any());
    }

    @Test
    void rejectsDuplicateDefinitionsAndMapperNames() {
        var definition = scope("same");
        config.setDefaultClientScopeDefinitions(List.of(definition));
        config.setOptionalClientScopeDefinitions(List.of(scope("same")));
        assertThrows(IllegalArgumentException.class, () -> service.createClient(resource));

        var protocolMapper = new ProtocolMapperConfig();
        protocolMapper.setName("duplicate");
        protocolMapper.setProtocolMapper("provider");
        definition.setProtocolMappers(List.of(protocolMapper, protocolMapper));
        config.setOptionalClientScopeDefinitions(null);
        assertThrows(IllegalArgumentException.class, () -> service.createClient(resource));
    }

    @Test
    void retainsConfiguredStringDefaultsWhenDefinitionsAreOmitted() {
        var existing = new ClientScopeRepresentation();
        existing.setName("fallback");
        existing.setId("fallback-id");
        when(realm.clientScopes()).thenReturn(scopes);
        when(scopes.findAll()).thenReturn(List.of(existing));
        var external = new ExtClientRepresentation();
        when(mapper.create(any())).thenReturn(external);
        var response = mock(Response.class);
        when(response.getStatus()).thenReturn(201);
        when(clients.create(external)).thenReturn(response);

        assertEquals(201, service.createClient(resource).getStatusCode());
        var captor = org.mockito.ArgumentCaptor.forClass(ClientRepresentation.class);
        verify(mapper).create(captor.capture());
        assertEquals(List.of("fallback"), captor.getValue().getDefaultClientScopes());
        verify(scopes, never()).create(any());
    }

    @Test
    void resolvesScopeCreatedConcurrently() {
        config.setDefaultClientScopeDefinitions(List.of(scope("new")));
        var created = new ClientScopeRepresentation();
        created.setName("new");
        created.setId("other-operator-id");
        when(realm.clientScopes()).thenReturn(scopes);
        when(scopes.findAll()).thenReturn(List.of(), List.of(created));
        var conflict = mock(Response.class);
        when(conflict.getStatusInfo()).thenReturn(Response.Status.CONFLICT);
        when(conflict.getStatus()).thenReturn(409);
        when(scopes.create(any())).thenReturn(conflict);
        var external = new ExtClientRepresentation();
        when(mapper.create(any())).thenReturn(external);
        var response = mock(Response.class);
        when(response.getStatus()).thenReturn(201);
        when(clients.create(external)).thenReturn(response);

        assertEquals(201, service.createClient(resource).getStatusCode());
        verify(conflict).close();
    }

    @Test
    void reportsScopeCreationFailure() {
        config.setDefaultClientScopeDefinitions(List.of(scope("new")));
        when(realm.clientScopes()).thenReturn(scopes);
        when(scopes.findAll()).thenReturn(List.of());
        var response = mock(Response.class);
        when(response.getStatusInfo()).thenReturn(Response.Status.BAD_REQUEST);
        when(response.getStatus()).thenReturn(400);
        when(scopes.create(any())).thenReturn(response);

        var error = assertThrows(IllegalStateException.class, () -> service.createClient(resource));
        assertTrue(error.getMessage().contains("HTTP 400"));
        verify(clients, never()).create(any());
        verify(response).close();
    }

    @Test
    void rejectsInvalidScopeNamesAndDefinitions() {
        config.setDefaultClientScopeDefinitions(Arrays.asList((ClientScopeConfig) null));
        assertEquals("Client scope definition must not be null",
                assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage());

        config.setDefaultClientScopeDefinitions(List.of(scope(null)));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("Client scope name"));
        config.setDefaultClientScopeDefinitions(List.of(scope("  ")));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("Client scope name"));
        config.setDefaultClientScopeDefinitions(null);
        config.setDefaultClientScopes(List.of(" "));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("Client scope name"));
    }

    @Test
    void rejectsInvalidMappers() {
        var definition = scope("defined");
        config.setDefaultClientScopeDefinitions(List.of(definition));
        definition.setProtocolMappers(Arrays.asList((ProtocolMapperConfig) null));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("Protocol mapper must not be null"));

        var mapperConfig = new ProtocolMapperConfig();
        definition.setProtocolMappers(List.of(mapperConfig));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("Protocol mapper name"));
        mapperConfig.setName("mapper");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("Protocol mapper provider"));
        mapperConfig.setProtocolMapper("provider");
        definition.setProtocolMappers(List.of(mapperConfig, mapperConfig));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("Duplicate protocol mapper"));
    }

    @Test
    void rejectsDefinitionsInBothScopeCategories() {
        config.setDefaultClientScopeDefinitions(List.of(scope("same")));
        config.setOptionalClientScopes(List.of("same"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("cannot be both default and optional"));

        config.setDefaultClientScopeDefinitions(null);
        config.setDefaultClientScopes(List.of("same"));
        config.setOptionalClientScopes(null);
        config.setOptionalClientScopeDefinitions(List.of(scope("same")));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.createClient(resource)).getMessage()
                .contains("cannot be both default and optional"));
    }

    @Test
    void detectsDuplicateAndNullDefinitionsInDefinitionMapping() throws Exception {
        var method = KeycloakAdminService.class.getDeclaredMethod("addScopeDefinitions", Map.class, List.class);
        method.setAccessible(true);
        var nullError = assertThrows(InvocationTargetException.class,
                () -> method.invoke(service, new LinkedHashMap<>(), Arrays.asList((ClientScopeConfig) null)));
        assertTrue(nullError.getCause().getMessage().contains("must not be null"));
        var duplicateError = assertThrows(InvocationTargetException.class,
                () -> method.invoke(service, new LinkedHashMap<>(), List.of(scope("same"), scope("same"))));
        assertTrue(duplicateError.getCause().getMessage().contains("Duplicate client scope definition"));
    }

    @Test
    void reportsSuccessfulCreationWhenScopeCannotBeFound() {
        config.setDefaultClientScopeDefinitions(List.of(scope("new")));
        when(realm.clientScopes()).thenReturn(scopes);
        when(scopes.findAll()).thenReturn(List.of());
        var response = mock(Response.class);
        when(response.getStatusInfo()).thenReturn(Response.Status.CREATED);
        when(response.getStatus()).thenReturn(201);
        when(scopes.create(any())).thenReturn(response);

        assertTrue(assertThrows(IllegalStateException.class, () -> service.createClient(resource)).getMessage()
                .contains("was not found after creation"));
        verify(response).close();
    }

    @Test
    void reportsConflictWhenScopeWasNotCreatedConcurrently() {
        config.setDefaultClientScopeDefinitions(List.of(scope("new")));
        when(realm.clientScopes()).thenReturn(scopes);
        when(scopes.findAll()).thenReturn(List.of());
        var response = mock(Response.class);
        when(response.getStatusInfo()).thenReturn(Response.Status.CONFLICT);
        when(response.getStatus()).thenReturn(409);
        when(scopes.create(any())).thenReturn(response);

        assertTrue(assertThrows(IllegalStateException.class, () -> service.createClient(resource)).getMessage()
                .contains("HTTP 409"));
        verify(response).close();
    }

    private ClientScopeConfig scope(String name) {
        var scope = new ClientScopeConfig();
        scope.setName(name);
        return scope;
    }
}
