package elnour.file;

import java.time.OffsetDateTime;

public class File {

    private final String name;
    private final long size;
    private final boolean directory;
    private final OffsetDateTime modifiedAt;

    public File(String name, long size, boolean directory, OffsetDateTime modifiedAt) {
        this.name = name;
        this.size = size;
        this.directory = directory;
        this.modifiedAt = modifiedAt;
    }

    public String getName() {
        return name;
    }

    public long getSize() {
        return size;
    }

    public boolean isDirectory() {
        return directory;
    }

    public OffsetDateTime getModifiedAt() {
        return modifiedAt;
    }

}
