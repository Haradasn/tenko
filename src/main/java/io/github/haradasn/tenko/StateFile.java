package io.github.haradasn.tenko;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;

/** 知らせ済みの異常を覚えておくファイル。 */
public final class StateFile {

    private final Path path;
    private final ObjectMapper json = new ObjectMapper();

    public StateFile(Path path) {
        this.path = path;
    }

    /** ファイルがなければ、何も知らせていない状態として扱う。 */
    public Map<String, Alerts.Kind> read() throws IOException {
        if (!Files.exists(path)) {
            return new TreeMap<>();
        }
        return json.readValue(path.toFile(), new TypeReference<TreeMap<String, Alerts.Kind>>() {});
    }

    /** 書いている途中で止まっても前の内容が残るよう、別のファイルに書いてから置き換える。 */
    public void write(Map<String, Alerts.Kind> state) throws IOException {
        Path directory = path.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "state", ".tmp");
        try {
            json.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), state);
            Files.move(temporary, path.toAbsolutePath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
