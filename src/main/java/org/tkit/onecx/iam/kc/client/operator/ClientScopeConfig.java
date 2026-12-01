package org.tkit.onecx.iam.kc.client.operator;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;

public class ClientScopeConfig {

    @JsonProperty(required = true)
    private String name;
    private String description;
    private String protocol;
    private Map<String, String> attributes;
    private List<ProtocolMapperConfig> protocolMappers;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getProtocol() {
        return protocol;
    }

    public void setProtocol(String protocol) {
        this.protocol = protocol;
    }

    public Map<String, String> getAttributes() {
        return attributes;
    }

    public void setAttributes(Map<String, String> attributes) {
        this.attributes = attributes;
    }

    public List<ProtocolMapperConfig> getProtocolMappers() {
        return protocolMappers;
    }

    public void setProtocolMappers(List<ProtocolMapperConfig> protocolMappers) {
        this.protocolMappers = protocolMappers;
    }
}
