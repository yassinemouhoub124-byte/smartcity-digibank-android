package com.example.smartcitydigibank;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Dao;
import androidx.room.Database;
import androidx.room.Entity;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.PrimaryKey;
import androidx.room.Query;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.sqlite.db.SupportSQLiteDatabase;

import java.util.List;

@Database(entities = {LocalDb.Account.class, LocalDb.Pending.class, LocalDb.Audit.class},
        version = 1, exportSchema = false)
abstract class LocalDb extends RoomDatabase {
    private static LocalDb instance;
    abstract Data data();

    static synchronized LocalDb open(Context context) {
        if (instance == null) instance = create(context, "digibank.db");
        return instance;
    }

    static LocalDb create(Context context, String filename) {
        return Room.databaseBuilder(context.getApplicationContext(), LocalDb.class, filename)
                .addCallback(new Callback() {
                    @Override
                    public void onCreate(@NonNull SupportSQLiteDatabase database) {
                        database.execSQL("CREATE TRIGGER audit_no_update BEFORE UPDATE ON audit "
                                + "BEGIN SELECT RAISE(ABORT, 'Audit journal is append-only'); END");
                        database.execSQL("CREATE TRIGGER audit_no_delete BEFORE DELETE ON audit "
                                + "BEGIN SELECT RAISE(ABORT, 'Audit journal is append-only'); END");
                    }
                }).build();
    }

    @Entity(tableName = "accounts")
    public static class Account {
        @PrimaryKey @NonNull public String user = "";
        @NonNull public String charger = "LOCKED";
        @NonNull public String receipt = "";
        @NonNull public String passId = "";
        public long passUntil;
        @NonNull public String meter = "UNKNOWN";
        @NonNull public String grid = "UNKNOWN";
        public long gridReadAt;
        @NonNull public String gate = "UNKNOWN";
        @NonNull public String light = "UNKNOWN";
    }

    @Entity(tableName = "pending")
    public static class Pending {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String user = "";
        @NonNull public String kind = "";
        @NonNull public String value = "";
        public long createdAt;
    }

    @Entity(tableName = "audit")
    public static class Audit {
        @PrimaryKey(autoGenerate = true) public long row;
        @NonNull public String user = "";
        @NonNull public String operation = "";
        @NonNull public String requestId = "";
        @NonNull public String nonce = "";
        @NonNull public String outcome = "";
        public long timestamp;
        public long elapsedMs;
    }

    @Dao
    public interface Data {
        @Query("SELECT * FROM accounts WHERE user = :user")
        Account account(String user);

        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void save(Account account);

        @Insert
        void enqueue(Pending pending);

        @Query("SELECT * FROM pending WHERE user = :user ORDER BY createdAt, rowid")
        List<Pending> pending(String user);

        @Query("DELETE FROM pending WHERE id = :id AND user = :user")
        void complete(String user, String id);

        @Insert
        void append(Audit event);

        @Query("SELECT * FROM audit WHERE user = :user ORDER BY row DESC LIMIT 35")
        List<Audit> audit(String user);
    }
}
