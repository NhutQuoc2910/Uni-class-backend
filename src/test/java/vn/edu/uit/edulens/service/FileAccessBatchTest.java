package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import vn.edu.uit.edulens.entity.StoredFile;
import vn.edu.uit.edulens.repository.*;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class FileAccessBatchTest {
    @Test
    void resolvesDistinctManagedFilesInOneLookupAndOmitsMissingAndExternalFiles() {
        StoredFileRepository repository = mock(StoredFileRepository.class);
        FileAccessService files = new FileAccessService(repository, mock(MaterialRepository.class),
                mock(AssignmentRepository.class), mock(SubmissionRepository.class), mock(UserRepository.class),
                mock(ClassAccessService.class), mock(AdminUrlValidator.class));
        String first = "/api/v1/storage/files/submissions/a.pdf";
        String missing = "/api/v1/storage/files/submissions/b.pdf";
        String unnamed = "/api/v1/storage/files/submissions/c.pdf";
        UUID owner = UUID.randomUUID();
        var keys = Set.of("submissions/a.pdf", "submissions/b.pdf", "submissions/c.pdf");
        when(repository.findAllById(keys)).thenReturn(List.of(
                new StoredFile("submissions/a.pdf", owner, "application/pdf", 10, Instant.now(), null, "Bài nộp.pdf"),
                new StoredFile("submissions/c.pdf", owner, "application/pdf", 10, Instant.now(), null, null)));
        assertEquals(Map.of(first, "Bài nộp.pdf"), files.displayNamesForLinkedFiles(
                Arrays.asList(first, first, missing, unnamed, "https://example.test/external.pdf", null)));
        verify(repository).findAllById(keys);
        verifyNoMoreInteractions(repository);
    }
}
