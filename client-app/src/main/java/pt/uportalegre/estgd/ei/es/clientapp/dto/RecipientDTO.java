package pt.uportalegre.estgd.ei.es.clientapp.dto;

public record RecipientDTO(
        String destination,
        String type
) {
    public RecipientDTO(String destination) {
        this(destination, "TO");
    }
}
