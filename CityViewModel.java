package com.example.smartcitydigibank;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CityViewModel extends AndroidViewModel {
    private final ExecutorService publicRequests = Executors.newSingleThreadExecutor();
    private final ExecutorService priorityRequests = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MutableLiveData<Screen> screen = new MutableLiveData<>(new Screen());
    private CityRepository repository;
    private boolean busy;
    private volatile boolean closed;

    static final class Screen {
        CityRepository.Snapshot data = new CityRepository.Snapshot();
        String message = "";
        boolean busy;
    }

    private interface Operation {
        String run(CityRepository repository) throws IOException, GeneralSecurityException;
    }

    public CityViewModel(@NonNull Application application) {
        super(application);
    }

    LiveData<Screen> screen() { return screen; }

    private void submit(boolean priority, Operation operation) {
        if (busy || closed) return;
        busy = true;
        Screen working = new Screen();
        working.data = screen.getValue().data;
        working.busy = true;
        working.message = "Working…";
        screen.setValue(working);
        ExecutorService executor = priority ? priorityRequests : publicRequests;
        executor.execute(() -> {
            Screen result = new Screen();
            try {
                if (repository == null) repository = new CityRepository(getApplication());
                result.message = operation.run(repository);
            } catch (IllegalStateException validation) {
                result.message = validation.getMessage();
            } catch (IOException network) {
                Log.w("CityController", "Connection failed", network);
                result.message = "Connection failed. Check that the mock controller is running.";
            } catch (GeneralSecurityException security) {
                Log.w("CityController", "Keystore operation failed", security);
                result.message = "Could not set up the secure session.";
            } catch (RuntimeException local) {
                Log.w("CityController", "Local operation failed", local);
                result.message = "Could not complete the local operation. See Android Logcat.";
            }
            if (repository != null) {
                try { result.data = repository.snapshot(); }
                catch (RuntimeException local) {
                    Log.w("CityController", "Local state unavailable", local);
                    result.message = "Local data could not be read.";
                }
            }
            main.post(() -> {
                if (closed) return;
                busy = false;
                screen.setValue(result);
            });
        });
    }

    void signIn(String user, String code) { submit(false, repo -> repo.signIn(user, code)); }
    void signOut() { submit(false, CityRepository::signOut); }
    void pay(String service, CryptoWalletAdapter currency) { submit(false, repo -> repo.pay(service, currency)); }
    void dispatch(CityCommand command, CityCommand.Fix fix) {
        submit(command.priority.equals("emergency"), repo -> repo.dispatch(command, fix));
    }
    void sync(CityCommand.Fix fix) { submit(false, repo -> repo.sync(fix)); }
    void refresh() { submit("RESPONDER".equals(screen.getValue().data.role), CityRepository::refresh); }

    @Override
    protected void onCleared() {
        closed = true;
        publicRequests.shutdown();
        priorityRequests.shutdown();
    }
}
