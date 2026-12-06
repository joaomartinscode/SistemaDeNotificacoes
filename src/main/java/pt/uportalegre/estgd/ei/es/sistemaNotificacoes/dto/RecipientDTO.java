package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto;

import jakarta.validation.constraints.NotBlank;

public record RecipientDTO(
        @NotBlank(message = "Recipient destination is required.")
        String destination,
        String type
) {
    public RecipientDTO(String destination) {
        this(destination, "TO");
    }
}
