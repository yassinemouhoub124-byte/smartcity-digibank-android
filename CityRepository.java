package com.example.smartcitydigibank;

import android.content.Context;
import android.os.SystemClock;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import javax.net.ssl.SSLException;

final class CityRepository {
    private final LocalDb database;
    private final LocalDb.Data data;
    private final SecurityGateway gateway = SecurityGateway.get();
    private final CityApi api;
    private Session session;
    private boolean live;
    private long lastLatency = -1;

    private static final class Session {
        final String user, role, token, keyId;

        Session(String user, CityApi.Reply reply) {
            this.user = user;
            role = reply.role;
            token = "Bearer " + reply.token;
            keyId = reply.keyId;
        }
    }

    static final class Snapshot {
        String role = "";
        LocalDb.Account account = new LocalDb.Account();
        List<LocalDb.Pending> pending = Collections.emptyList();
        List<LocalDb.Audit> audit = Collections.emptyList();
        boolean live;
        long latency = -1;
        long p95 = -1;
    }

    CityRepository(Context context) throws GeneralSecurityException, IOException {
        api = CityApi.open(context);
        database = LocalDb.open(context);
        data = database.data();
    }

    private static String id() { return UUID.randomUUID().toString(); }

    private LocalDb.Account account() {
        LocalDb.Account account = data.account(session.user);
        if (account == null) {
            account = new LocalDb.Account();
            account.user = session.user;
        }
        return account;
    }

    Snapshot snapshot() {
        Snapshot snap = new Snapshot();
        if (session == null) return snap;
        snap.role = session.role;
        snap.account = account();
        snap.pending = data.pending(session.user);
        snap.audit = data.audit(session.user);
        snap.live = live;
        snap.latency = lastLatency;
        List<Long> latencies = new ArrayList<>();
        for (LocalDb.Audit row : snap.audit) {
            if (row.operation.equals("UNLOCK_CHARGER") && row.outcome.equals("APPLIED")) {
                latencies.add(row.elapsedMs);
            }
        }
        if (!latencies.isEmpty()) {
            Collections.sort(latencies);
            snap.p95 = latencies.get((int) Math.ceil(latencies.size() * .95) - 1);
        }
        return snap;
    }

    String signIn(String user, String code) throws IOException, GeneralSecurityException {
        if (!"resident".equals(user) && !"responder".equals(user)) return "Choose a demo account.";
        CityApi.Reply reply = CityApi.execute(api.signIn(new CityApi.Login(user, code)));
        if (!reply.accepted()) return reply.message;
        gateway.importSessionKey(reply.keyId, reply.key);
        reply.key = null;
        if (session != null) gateway.forget(session.keyId);
        session = new Session(user, reply);
        live = true;
        lastLatency = -1;
        data.save(account());
        return "Demo account signed in.";
    }

    String signOut() throws GeneralSecurityException, IOException {
        if (session != null) {
            String keyId = session.keyId;
            session = null;
            live = false;
            lastLatency = -1;
            gateway.forget(keyId);
        }
        return "Signed out.";
    }

    private void require(String role) {
        if (session == null) throw new IllegalStateException("Sign in to use city services.");
        if (!session.role.equals(role)) throw new IllegalStateException("This account cannot perform that action.");
    }

    String pay(String service, CryptoWalletAdapter currency) throws GeneralSecurityException, IOException {
        require("RESIDENT");
        if (!service.equals("CHARGER") && !service.equals("TRANSIT")) return "Unknown service.";
        if (data.pending(session.user).stream().anyMatch(row -> row.kind.equals(service))) {
            return "A payment for this service is already queued.";
        }
        if (service.equals("CHARGER") && account().charger.equals("PAID")) {
            return "The charger already has a settled payment.";
        }
        return settle(queue(service, currency.name()));
    }

    String dispatch(CityCommand command, CityCommand.Fix fix) throws GeneralSecurityException, IOException {
        require(command.role);
        checkLocation(fix);
        LocalDb.Pending operation = null;
        if (command == CityCommand.UNLOCK_CHARGER) {
            LocalDb.Account account = account();
            if (!account.charger.equals("PAID")) return "Settle the charger payment first.";
            if (data.pending(session.user).stream().anyMatch(row -> row.kind.equals(command.name()))) {
                return "An unlock is queued. Use Sync queued work.";
            }
            operation = queue(command.name(), account.receipt);
        }
        return verifyAndDispatch(command, fix, operation);
    }

    private void checkLocation(CityCommand.Fix fix) {
        if (fix == null || !fix.nearSite(System.currentTimeMillis())) {
            throw new IllegalStateException("A fresh, precise GPS fix within 150 m of the demo site is required.");
        }
    }

    private LocalDb.Pending queue(String kind, String value) {
        LocalDb.Pending pending = new LocalDb.Pending();
        pending.id = id();
        pending.user = session.user;
        pending.kind = kind;
        pending.value = value;
        pending.createdAt = System.currentTimeMillis();
        data.enqueue(pending);
        return pending;
    }

    String sync(CityCommand.Fix fix) throws GeneralSecurityException, IOException {
        require("RESIDENT");
        List<LocalDb.Pending> pending = data.pending(session.user);
        if (pending.isEmpty()) return "The offline queue is empty.";
        String result = "";
        for (LocalDb.Pending row : pending) {
            if (row.kind.equals(CityCommand.UNLOCK_CHARGER.name())) {
                if (fix == null || !fix.nearSite(System.currentTimeMillis())) {
                    return "Queued unlock needs a fresh GPS fix at the demo site.";
                }
                result = verifyAndDispatch(CityCommand.UNLOCK_CHARGER, fix, row);
            } else {
                result = settle(row);
            }
            if (!live) return result;
        }
        return result;
    }

    private String settle(LocalDb.Pending operation) throws IOException {
        final long started = SystemClock.elapsedRealtime();
        CityApi.Reply reply;
        try {
            reply = CityApi.execute(api.pay(session.token,
                    CryptoWalletAdapter.currency(operation.value).payment(operation.id, operation.kind)));
            live = true;
        } catch (IOException failure) {
            return unavailable("PAY_" + operation.kind, operation.id, "", started, operation, failure);
        }
        database.runInTransaction(() -> {
            if (reply.accepted()) {
                LocalDb.Account account = account();
                if (operation.kind.equals("CHARGER")) {
                    account.charger = "PAID";
                    account.receipt = reply.receiptId;
                } else {
                    account.passId = reply.receiptId;
                    account.passUntil = reply.validUntil;
                }
                data.save(account);
            }
            if (terminal(reply)) data.complete(session.user, operation.id);
            audit("PAY_" + operation.kind, operation.id, "", reply.code, started);
        });
        return message(reply);
    }

    private String verifyAndDispatch(CityCommand type, CityCommand.Fix fix, LocalDb.Pending operation)
            throws GeneralSecurityException, IOException {
        require(type.role);
        checkLocation(fix);
        long started = SystemClock.elapsedRealtime();
        String requestId = operation == null ? id() : operation.id;
        String receipt = operation == null ? "" : operation.value;
        CityApi.Command command = new CityApi.Command(requestId, type, receipt, fix,
                System.currentTimeMillis(), id());
        command.signature = gateway.sign(session.keyId, command);
        audit(type.name(), requestId, command.nonce, "DISPATCHED", started);
        CityApi.Reply reply;
        try {
            reply = CityApi.execute(api.command(session.token, type.priority, command));
            live = true;
        } catch (IOException failure) {
            return unavailable(type.name(), requestId, command.nonce, started, operation, failure);
        }
        database.runInTransaction(() -> {
            if (reply.accepted()) {
                LocalDb.Account account = account();
                switch (type) {
                    case UNLOCK_CHARGER: account.charger = "UNLOCKED"; account.receipt = ""; break;
                    case EMERGENCY_OVERRIDE: account.gate = reply.actuator; break;
                    case TOGGLE_STREETLIGHT: account.light = reply.actuator; break;
                }
                data.save(account);
            }
            if (operation != null && terminal(reply)) data.complete(session.user, operation.id);
            audit(type.name(), requestId, command.nonce, reply.code, started);
        });
        lastLatency = SystemClock.elapsedRealtime() - started;
        return message(reply);
    }

    private boolean terminal(CityApi.Reply reply) {
        return reply.accepted() || reply.http >= 400 && reply.http < 500
                && !reply.code.equals("SIGN_IN_REQUIRED") && !reply.code.equals("LOCATION_DENIED")
                && !reply.code.equals("STALE") && !reply.code.equals("REPLAY");
    }

    private String message(CityApi.Reply reply) {
        if (reply.code.equals("SIGN_IN_REQUIRED")) return "Session expired. Sign out, then sign in again.";
        return reply.message;
    }

    private String unavailable(String name, String requestId, String nonce, long started,
                               LocalDb.Pending row, IOException failure) {
        live = false;
        boolean tls = failure instanceof SSLException;
        String outcome = tls ? "TLS_REJECTED" : row == null ? "OFFLINE" : "QUEUED";
        audit(name, requestId, nonce, outcome, started);
        if (tls) return "TLS verification rejected the controller connection.";
        return row == null ? "CityController is unreachable. Action was not confirmed."
                : "CityController is unreachable. Work saved to the offline queue.";
    }

    private void audit(String operation, String requestId, String nonce, String outcome, long started) {
        LocalDb.Audit entry = new LocalDb.Audit();
        entry.user = session.user;
        entry.operation = operation;
        entry.requestId = requestId;
        entry.nonce = nonce;
        entry.outcome = outcome;
        entry.timestamp = System.currentTimeMillis();
        entry.elapsedMs = SystemClock.elapsedRealtime() - started;
        data.append(entry);
    }

    String refresh() throws IOException {
        if (session == null) return "Sign in to refresh city status.";
        final long started = SystemClock.elapsedRealtime();
        CityApi.Reply reply;
        try {
            reply = CityApi.execute(api.status(session.token, session.role.equals("RESPONDER") ? "emergency" : "normal"));
            live = true;
        } catch (IOException failure) {
            unavailable("GRID_STATUS", "", "", started, null, failure);
            return "Live status unavailable. Showing the last cached reading.";
        }
        if (!reply.accepted()) return message(reply);
        LocalDb.Account account = account();
        account.meter = reply.meter;
        account.grid = reply.grid;
        account.gridReadAt = reply.serverTime;
        account.light = reply.streetlight;
        data.save(account);
        return "City status updated.";
    }

}

