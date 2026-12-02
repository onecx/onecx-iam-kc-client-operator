package org.tkit.onecx.iam.kc.client.operator.service;

import java.util.*;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.ClientResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.ClientScopeRepresentation;
import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.tkit.onecx.iam.kc.client.operator.ClientScopeConfig;
import org.tkit.onecx.iam.kc.client.operator.KCConfig;
import org.tkit.onecx.iam.kc.client.operator.KeycloakClient;
import org.tkit.onecx.iam.kc.client.operator.ProtocolMapperConfig;
import org.tkit.onecx.iam.kc.client.operator.config.KCClientConfig;
import org.tkit.onecx.iam.kc.client.operator.config.KCDefaultConfig;
import org.tkit.onecx.iam.kc.client.operator.models.ClientRepresentationMapper;

@ApplicationScoped
public class KeycloakAdminService {

    private static final Logger log = LoggerFactory.getLogger(KeycloakAdminService.class);

    public static final String UI_TYPE = "ui";
    public static final String MACHINE_TYPE = "machine";

    public static final String PROTOCOL_OPENID_CONNECT = "openid-connect";
    private static final String CLIENT_SCOPE = "Client scope";

    @Inject
    Keycloak keycloak;

    @Inject
    KCClientConfig kcClientConfig;

    @Inject
    ClientRepresentationMapper mapper;

    @ActivateRequestContext
    public CreateClientResponse createClient(KeycloakClient keycloakClient) {
        var spec = keycloakClient.getSpec();
        var clientId = spec.getKcConfig().getClientId();
        var realm = spec.getRealm() != null ? spec.getRealm() : kcClientConfig.realm();
        ClientRepresentation client = null;
        KCDefaultConfig clientDefaultConfig;
        List<ClientRepresentation> clients = keycloak.realm(realm).clients().findByClientId(clientId);
        client = clients.isEmpty() ? new ClientRepresentation() : clients.get(0);

        if (UI_TYPE.equalsIgnoreCase(spec.getType())) {
            clientDefaultConfig = kcClientConfig.config().get(UI_TYPE.toLowerCase());
            prepareUpdateClient(client, spec.getKcConfig(), clientDefaultConfig);
        } else if (MACHINE_TYPE.equalsIgnoreCase(spec.getType())) {
            clientDefaultConfig = kcClientConfig.config().get(MACHINE_TYPE.toLowerCase());
            prepareUpdateClient(client, spec.getKcConfig(), clientDefaultConfig);
        } else {
            throw new TypeNotSupportedException(spec.getType());
        }

        validateScopeMembership(client, spec.getKcConfig());
        if (Boolean.TRUE.equals(clientDefaultConfig.addDefaultScopes())) {
            var defaultScopesKC = keycloak.realm(realm).getDefaultDefaultClientScopes().stream()
                    .filter(csr -> csr.getProtocol().equals(PROTOCOL_OPENID_CONNECT)).map(ClientScopeRepresentation::getName)
                    .collect(Collectors.toSet());
            var optionalScopesKC = keycloak.realm(realm).getDefaultOptionalClientScopes().stream()
                    .filter(csr -> csr.getProtocol().equals(PROTOCOL_OPENID_CONNECT)).map(ClientScopeRepresentation::getName)
                    .collect(Collectors.toSet());

            // add default/optional scopes from realm
            client.getDefaultClientScopes().addAll(defaultScopesKC);
            client.getOptionalClientScopes().addAll(optionalScopesKC);
        }

        var scopeNametoIdMap = checkAndCreateScopes(client, spec.getKcConfig(), realm);

        if (clients.isEmpty()) {
            // do create
            var extClient = mapper.create(client);
            try (var resp = keycloak.realm(realm).clients().create(extClient)) {
                return CreateClientResponse.of(resp.getStatus(), resp.readEntity(String.class));
            }
        } else {
            // do update
            var defaultClientScopeNames = client.getDefaultClientScopes();
            var optionalClientScopeNames = client.getOptionalClientScopes();
            var clientToUpdate = keycloak.realm(realm).clients().get(clients.get(0).getId());
            var extClient = mapper.create(client);
            clientToUpdate.update(extClient);
            // update default client scopes
            var toRemove = clientToUpdate.getDefaultClientScopes().stream()
                    .filter(rep -> !defaultClientScopeNames.contains(rep.getName())).map(ClientScopeRepresentation::getId)
                    .collect(Collectors.toSet());
            var toAdd = client.getDefaultClientScopes().stream().map(scopeNametoIdMap::get)
                    .collect(Collectors.toCollection(ArrayList::new));
            toAdd.removeAll(clientToUpdate.getDefaultClientScopes().stream().map(ClientScopeRepresentation::getId)
                    .collect(Collectors.toSet()));
            toRemove.forEach(scope -> removeDefaultClientScope(clientToUpdate, scope));
            toAdd.forEach(scope -> addDefaultClientScope(clientToUpdate, scope));
            // update optional client scopes
            var toRemoveOpt = clientToUpdate.getOptionalClientScopes().stream()
                    .filter(rep -> !optionalClientScopeNames.contains(rep.getName())).map(ClientScopeRepresentation::getId)
                    .collect(Collectors.toSet());
            var toAddOpt = client.getOptionalClientScopes().stream().map(scopeNametoIdMap::get)
                    .collect(Collectors.toCollection(ArrayList::new));
            toAddOpt.removeAll(clientToUpdate.getOptionalClientScopes().stream().map(ClientScopeRepresentation::getId)
                    .collect(Collectors.toSet()));
            toRemoveOpt.forEach(scope -> removeOptClientScope(clientToUpdate, scope));
            toAddOpt.forEach(scope -> addOptClientScope(clientToUpdate, scope));

            return CreateClientResponse.of(Response.Status.OK.getStatusCode());
        }
    }

    @ActivateRequestContext
    public void deleteClient(KeycloakClient keycloakClient) {
        var spec = keycloakClient.getSpec();
        var clientId = spec.getKcConfig().getClientId();
        var realm = spec.getRealm() != null ? spec.getRealm() : kcClientConfig.realm();

        List<ClientRepresentation> clients = keycloak.realm(realm).clients().findByClientId(clientId);
        if (!clients.isEmpty()) {
            keycloak.realm(realm).clients().get(clients.get(0).getId()).remove();
        }
    }

    void addDefaultClientScope(ClientResource cr, String clientScope) {
        try {
            cr.addDefaultClientScope(clientScope);
        } catch (Exception e) {
            log.error("Error adding default client scope {}", clientScope, e);
        }
    }

    void removeDefaultClientScope(ClientResource cr, String clientScope) {
        try {
            cr.removeDefaultClientScope(clientScope);
        } catch (Exception e) {
            log.error("Error removing default client scope {}", clientScope, e);
        }
    }

    void addOptClientScope(ClientResource cr, String clientScope) {
        try {
            cr.addOptionalClientScope(clientScope);
        } catch (Exception e) {
            log.error("Error adding optional client scope {}", clientScope, e);
        }
    }

    void removeOptClientScope(ClientResource cr, String clientScope) {
        try {
            cr.removeOptionalClientScope(clientScope);
        } catch (Exception e) {
            log.error("Error removing optional client scope {}", clientScope, e);
        }
    }

    private Map<String, String> checkAndCreateScopes(ClientRepresentation clientRepresentation, KCConfig config, String realm) {
        Map<String, ClientScopeRepresentation> definitions = new LinkedHashMap<>();
        addScopeDefinitions(definitions, config.getDefaultClientScopeDefinitions());
        addScopeDefinitions(definitions, config.getOptionalClientScopeDefinitions());

        var names = new LinkedHashSet<>(clientRepresentation.getDefaultClientScopes());
        names.addAll(clientRepresentation.getOptionalClientScopes());
        names.forEach(name -> requireName(name, CLIENT_SCOPE));

        var kcScopesMap = scopeIds(realm);
        for (String name : names) {
            if (!kcScopesMap.containsKey(name)) {
                var scope = definitions.get(name);
                if (scope == null) {
                    scope = new ClientScopeRepresentation();
                    scope.setId(name);
                    scope.setName(name);
                    scope.setProtocol(PROTOCOL_OPENID_CONNECT);
                    scope.setDescription("Generated scope " + name + " by operator");
                }
                createClientScope(scope, realm);
                kcScopesMap = scopeIds(realm);
                if (!kcScopesMap.containsKey(name)) {
                    throw new IllegalStateException("Client scope " + name + " was not found after creation in realm " + realm);
                }
            }
        }
        return kcScopesMap;
    }

    private Map<String, String> scopeIds(String realm) {
        return keycloak.realm(realm).clientScopes().findAll().stream()
                .collect(Collectors.toMap(ClientScopeRepresentation::getName, ClientScopeRepresentation::getId));
    }

    private void addScopeDefinitions(Map<String, ClientScopeRepresentation> definitions, List<ClientScopeConfig> configs) {
        if (configs == null) {
            return;
        }
        for (var config : configs) {
            if (config == null) {
                throw new IllegalArgumentException("Client scope definition must not be null");
            }
            requireName(config.getName(), CLIENT_SCOPE);
            var scope = new ClientScopeRepresentation();
            scope.setName(config.getName());
            scope.setDescription(config.getDescription());
            scope.setProtocol(resolveValue(config.getProtocol(), PROTOCOL_OPENID_CONNECT));
            scope.setAttributes(config.getAttributes());
            if (config.getProtocolMappers() != null) {
                scope.setProtocolMappers(createProtocolMappers(config, scope.getProtocol()));
            }
            if (definitions.putIfAbsent(config.getName(), scope) != null) {
                throw new IllegalArgumentException("Duplicate client scope definition " + config.getName());
            }
        }
    }

    private List<ProtocolMapperRepresentation> createProtocolMappers(ClientScopeConfig config, String scopeProtocol) {
        var mappers = new ArrayList<ProtocolMapperRepresentation>();
        var mapperNames = new HashSet<String>();
        for (ProtocolMapperConfig mapperConfig : config.getProtocolMappers()) {
            if (mapperConfig == null) {
                throw new IllegalArgumentException("Protocol mapper must not be null for client scope " + config.getName());
            }
            requireName(mapperConfig.getName(), "Protocol mapper");
            requireName(mapperConfig.getProtocolMapper(), "Protocol mapper provider");
            if (!mapperNames.add(mapperConfig.getName())) {
                throw new IllegalArgumentException("Duplicate protocol mapper " + mapperConfig.getName()
                        + " in client scope " + config.getName());
            }
            var protocolMapper = new ProtocolMapperRepresentation();
            protocolMapper.setName(mapperConfig.getName());
            protocolMapper.setProtocol(resolveValue(mapperConfig.getProtocol(), scopeProtocol));
            protocolMapper.setProtocolMapper(mapperConfig.getProtocolMapper());
            protocolMapper.setConfig(mapperConfig.getConfig());
            mappers.add(protocolMapper);
        }
        return mappers;
    }

    private void requireName(String value, String description) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(description + " name must not be blank");
        }
    }

    private void validateScopeMembership(ClientRepresentation client, KCConfig config) {
        var overlaps = new HashSet<>(client.getDefaultClientScopes());
        overlaps.retainAll(client.getOptionalClientScopes());
        if (config.getDefaultClientScopeDefinitions() != null) {
            for (var definition : config.getDefaultClientScopeDefinitions()) {
                if (overlaps.contains(definition.getName())) {
                    throw new IllegalArgumentException("Client scope " + definition.getName()
                            + " cannot be both default and optional");
                }
            }
        }
        if (config.getOptionalClientScopeDefinitions() != null) {
            for (var definition : config.getOptionalClientScopeDefinitions()) {
                if (overlaps.contains(definition.getName())) {
                    throw new IllegalArgumentException("Client scope " + definition.getName()
                            + " cannot be both default and optional");
                }
            }
        }
    }

    private void createClientScope(ClientScopeRepresentation clientScope, String realm) {
        try (var resp = keycloak.realm(realm).clientScopes().create(clientScope)) {
            if (resp.getStatusInfo().getFamily() != Response.Status.Family.SUCCESSFUL
                    && !(resp.getStatus() == Response.Status.CONFLICT.getStatusCode()
                            && scopeIds(realm).containsKey(clientScope.getName()))) {
                throw new IllegalStateException("Failed to create client scope " + clientScope.getName() + " in realm "
                        + realm + ": HTTP " + resp.getStatus());
            }
            log.info("Client scope {} creation ended with status {}", clientScope.getName(), resp.getStatus());
        }
    }

    private void prepareUpdateClient(ClientRepresentation clientRepresentation, KCConfig client,
            KCDefaultConfig defaultConfig) {
        clientRepresentation.setClientId(client.getClientId());
        clientRepresentation.setDescription(client.getDescription());

        clientRepresentation.setEnabled(resolveValue(client.getEnabled(), defaultConfig.enabled()));
        clientRepresentation.setClientAuthenticatorType(
                resolveValue(client.getClientAuthenticatorType(), defaultConfig.clientAuthenticatorType()));
        clientRepresentation.setSecret(client.getPassword());
        clientRepresentation.setRedirectUris(
                resolveValue(client.getRedirectUris(), defaultConfig.redirectUris().orElse(new ArrayList<>())));
        clientRepresentation
                .setWebOrigins(resolveValue(client.getWebOrigins(), defaultConfig.webOrigins().orElse(new ArrayList<>())));
        clientRepresentation.setBearerOnly(resolveValue(client.getBearerOnly(), defaultConfig.bearerOnly()));
        clientRepresentation
                .setStandardFlowEnabled(resolveValue(client.getStandardFlowEnabled(), defaultConfig.standardFlowEnabled()));
        clientRepresentation
                .setImplicitFlowEnabled(resolveValue(client.getImplicitFlowEnabled(), defaultConfig.implicitFlowEnabled()));
        clientRepresentation.setDirectAccessGrantsEnabled(
                resolveValue(client.getDirectAccessGrantsEnabled(), defaultConfig.directAccessGrantsEnabled()));
        clientRepresentation.setServiceAccountsEnabled(
                resolveValue(client.getServiceAccountsEnabled(), defaultConfig.serviceAccountsEnabled()));
        clientRepresentation.setPublicClient(resolveValue(client.getPublicClient(), defaultConfig.publicClient()));
        clientRepresentation.setProtocol(resolveValue(client.getProtocol(), defaultConfig.protocol()));
        clientRepresentation.setAttributes(resolveValue(client.getAttributes(), defaultConfig.attributes()));

        clientRepresentation.setDefaultClientScopes(resolveScopeNames(client.getDefaultClientScopes(),
                client.getDefaultClientScopeDefinitions(), defaultConfig.defaultClientScopes().orElse(List.of())));
        clientRepresentation.setOptionalClientScopes(resolveScopeNames(client.getOptionalClientScopes(),
                client.getOptionalClientScopeDefinitions(), defaultConfig.optionalClientScopes().orElse(List.of())));
    }

    private List<String> resolveScopeNames(List<String> names, List<ClientScopeConfig> definitions, List<String> defaults) {
        var result = new LinkedHashSet<String>();
        if (names == null && definitions == null) {
            result.addAll(defaults);
        } else {
            if (names != null) {
                result.addAll(names);
            }
            if (definitions != null) {
                for (var definition : definitions) {
                    if (definition == null) {
                        throw new IllegalArgumentException("Client scope definition must not be null");
                    }
                    requireName(definition.getName(), CLIENT_SCOPE);
                    result.add(definition.getName());
                }
            }
        }
        return new ArrayList<>(result);
    }

    private Map<String, String> resolveValue(Map<String, String> value, Map<String, String> defaultValue) {
        Map<String, String> finalMap = new HashMap<>(defaultValue);

        if (value != null) {
            finalMap.putAll(value);
        }

        return finalMap;
    }

    private List<String> resolveValue(List<String> value, List<String> defaultValue) {
        if (value != null) {
            return new ArrayList<>(value);
        }

        return new ArrayList<>(defaultValue);
    }

    private Boolean resolveValue(Boolean value, Boolean defaultValue) {
        if (value != null) {
            return value;
        }

        return defaultValue;
    }

    private String resolveValue(String value, String defaultValue) {
        if (value != null) {
            return value;
        }

        return defaultValue;
    }

    public static class CreateClientResponse {
        private final int statusCode;
        private final String message;

        public static CreateClientResponse of(int statusCode) {
            return of(statusCode, null);
        }

        public static CreateClientResponse of(int statusCode, String message) {
            return new CreateClientResponse(statusCode, message);
        }

        private CreateClientResponse(int statusCode, String message) {
            this.message = message;
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }

        public String getMessage() {
            return message;
        }
    }

}
