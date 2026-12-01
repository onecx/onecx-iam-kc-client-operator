package org.tkit.onecx.iam.kc.client.operator;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;

public class ProtocolMapperConfig {

    @JsonProperty(required = true)
    private String name;
    private String protocol;
    @JsonProperty(required = true)
    private String protocolMapper;
    private Map<String, String> config;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getProtocol() {
        return protocol;
    }

    public void setProtocol(String protocol) {
        this.protocol = protocol;
    }

    public String getProtocolMapper() {
        return protocolMapper;
    }

    public void setProtocolMapper(String protocolMapper) {
        this.protocolMapper = protocolMapper;
    }

    public Map<String, String> getConfig() {
        return config;
    }

    public void setConfig(Map<String, String> config) {
        this.config = config;
    }
}
