package elnour.user;

public class User {

    private long id;
    private String username;
    private String passwordHash;
    private long storageUsed;

    public User(long id, String username, String passwordHash, long storageUsed) {
        this.id = id;
        this.username = username;
        this.passwordHash = passwordHash;
        this.storageUsed = storageUsed;
    }

    public long getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public long getStorageUsed() {
        return storageUsed;
    }
    
}
