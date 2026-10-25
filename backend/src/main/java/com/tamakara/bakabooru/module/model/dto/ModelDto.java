package com.tamakara.bakabooru.module.model.dto;

import com.tamakara.bakabooru.module.model.entity.Model;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ModelDto {
    private String id;
    private String name;
    private String capability;
    private String type;
    private String huggingFaceUrl;
    private Integer concurrency;
    private Integer dimension;
    private String status;
    private String artifactState;
    private boolean enabled;
    private boolean restartRequired;
    private java.util.List<String> capabilities;
    private String errorMessage;

    public static ModelDto from(Model model) {
        ModelDto dto = new ModelDto();
        dto.id = model.getId();
        dto.name = model.getName();
        dto.capability = model.getCapability();
        dto.type = model.getModelType() == null ? ("TAGGING".equals(model.getCapability()) ? "TAGGER" : "CLIP") : model.getModelType();
        dto.huggingFaceUrl = huggingFaceUrl(dto.id);
        dto.dimension = model.getDimension();
        dto.status = model.getStatus();
        dto.artifactState = "READY".equals(model.getStatus()) ? "READY"
                : "RESTART_REQUIRED".equals(model.getStatus()) ? "RESTART_REQUIRED"
                : "DOWNLOADING".equals(model.getStatus()) ? "DOWNLOADING"
                : "PARTIAL".equals(model.getStatus()) ? "PARTIAL"
                : "FAILED".equals(model.getStatus()) ? "FAILED" : "NOT_INSTALLED";
        dto.capabilities = "TAGGER".equals(dto.type)
                ? java.util.List.of("TAGS")
                : java.util.List.of("IMAGE_EMBEDDING", "TEXT_EMBEDDING");
        return dto;
    }

    public static ModelDto from(Model model, boolean enabled, String errorMessage) {
        ModelDto dto = from(model);
        dto.enabled = enabled;
        dto.restartRequired = "RESTART_REQUIRED".equals(dto.artifactState);
        dto.errorMessage = errorMessage;
        return dto;
    }

    public static ModelDto fromRemote(java.util.Map<?, ?> model) {
        ModelDto dto = new ModelDto();
        dto.id = value(model, "id");
        dto.name = value(model, "name");
        dto.type = value(model, "type");
        dto.huggingFaceUrl = value(model, "huggingFaceUrl");
        if (dto.huggingFaceUrl == null) dto.huggingFaceUrl = huggingFaceUrl(dto.id);
        Object concurrency = model.get("concurrency");
        dto.concurrency = concurrency instanceof Number n ? n.intValue() : null;
        Object dimension = model.get("dimension");
        dto.dimension = dimension instanceof Number n ? n.intValue() : null;
        dto.artifactState = value(model, "artifactState");
        dto.restartRequired = "RESTART_REQUIRED".equals(dto.artifactState);
        Object capabilities = model.get("capabilities");
        if (capabilities instanceof java.util.List<?> list) {
            dto.capabilities = list.stream().map(String::valueOf).toList();
        } else {
            dto.capabilities = java.util.List.of();
        }
        dto.errorMessage = value(model, "errorMessage");
        return dto;
    }

    private static String value(java.util.Map<?, ?> model, String key) {
        Object value = model.get(key);
        return value == null ? null : value.toString();
    }

    private static String huggingFaceUrl(String id) {
        if ("camie-tagger-v2".equals(id)) return "https://huggingface.co/Camais03/camie-tagger-v2";
        if ("clip-vit-base-patch32".equals(id)) return "https://huggingface.co/Xenova/clip-vit-base-patch32";
        return null;
    }
}
