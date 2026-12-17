package ch.sbb.polarion.extension.docx_exporter.rest.model.settings.stylepackage;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString
@EqualsAndHashCode(callSuper = false)
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Unique document identifier data")
public class DocIdentifier {

    @Schema(description = "Project ID")
    private @NotNull String projectId;

    @Schema(description = "Space ID")
    private @NotNull String spaceId;

    @Schema(description = "Document name")
    private @NotNull String documentName;

    @Schema(description = "The revision the document is open at, or the baseline revision. Matching queries run against HEAD when it is omitted")
    private @Nullable String revision;

    @Schema(description = "The collection the document is open from, as ExportParams.collection names it. Without a revision, matching queries run at the revision the collection holds the document at")
    private @Nullable String collection;

    public DocIdentifier(@NotNull String projectId, @NotNull String spaceId, @NotNull String documentName) {
        this(projectId, spaceId, documentName, null, null);
    }
}
