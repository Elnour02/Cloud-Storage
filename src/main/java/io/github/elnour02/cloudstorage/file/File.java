package io.github.elnour02.cloudstorage.file;

import java.time.OffsetDateTime;

public class File {

    private final long id;
    private final String name;
    private final long size;
    private final String mimeType;
    private final boolean directory;
    private final OffsetDateTime modifiedAt;

    public File(long id, String name, long size, String mimeType, boolean directory, OffsetDateTime modifiedAt) {
        this.id = id;
        this.name = name;
        this.size = size;
        this.mimeType = mimeType;
        this.directory = directory;
        this.modifiedAt = modifiedAt;
    }

    public long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public long getSize() {
        return size;
    }

    public String getMimeType() {
        return mimeType;
    }

    public boolean isDirectory() {
        return directory;
    }

    public OffsetDateTime getModifiedAt() {
        return modifiedAt;
    }

}
