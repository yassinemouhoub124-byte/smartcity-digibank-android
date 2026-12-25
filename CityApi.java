package com.example.smartcitydigibank;

import android.content.Context;

import com.google.gson.Gson;

import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateFactory;
import java.util.concurrent.TimeUnit;

import okhttp3.CertificatePinner;
import okhttp3.OkHttpClient;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.Header;
import retrofit2.http.POST;

interface CityApi {
    String HOST = "10.0.2.2";
    String AUTH = "Authorization";
    String PRIORITY = "X-City-Priority";

    @POST("v1/sessions")
    Call<Reply> signIn(@Body Login request);

    @POST("v1/payments")
    Call<Reply> pay(@Header(AUTH) String token, @Body CryptoWalletAdapter.Payment request);

    @POST("v1/commands")
    Call<Reply> command(@Header(AUTH) String token, @Header(PRIORITY) String priority,
                        @Body Command request);

    @GET("v1/status")
    Call<Reply> status(@Header(AUTH) String token, @Header(PRIORITY) String priority);

    static CityApi open(Context context) throws GeneralSecurityException, IOException {
        String pin;
        try (InputStream certificate = context.getResources().openRawResource(R.raw.citycontroller_ca)) {
            pin = CertificatePinner.pin(CertificateFactory.getInstance("X.509").generateCertificate(certificate));
        }
        OkHttpClient client = new OkHttpClient.Builder()
                .certificatePinner(new CertificatePinner.Builder().add(HOST, pin).build())
                .connectTimeout(1500, TimeUnit.MILLISECONDS)
                .callTimeout(2500, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .build();
        return new Retrofit.Builder().baseUrl("https://" + HOST + ":8443/")
                .client(client).addConverterFactory(GsonConverterFactory.create())
                .build().create(CityApi.class);
    }

    static Reply execute(Call<Reply> call) throws IOException {
        Response<Reply> response = call.execute();
        Reply result = response.body();
        if (result == null) {
            try (ResponseBody body = response.errorBody()) {
                if (body != null) {
                    try {
                        result = new Gson().fromJson(body.charStream(), Reply.class);
                    } catch (RuntimeException malformed) {
                        result = null;
                    }
                }
            }
        }
        if (result == null || result.code == null) {
            throw new IOException("CityController returned no usable response.");
        }
        result.http = response.code();
        return result;
    }

    final class Login {
        final String user;
        final String code;
        Login(String user, String code) { this.user = user; this.code = code; }
    }

    final class Command {
        final String id;
        final String action;
        final String asset;
        final String receipt;
        final int lat;
        final int lon;
        final int accuracy;
        final long locatedAt;
        final long timestamp;
        final String nonce;
        String signature;

        Command(String id, CityCommand type, String receipt, CityCommand.Fix fix, long now, String nonce) {
            this.id = id;
            action = type.name();
            asset = type.asset;
            this.receipt = receipt;
            lat = fix.lat;
            lon = fix.lon;
            accuracy = fix.accuracy;
            locatedAt = fix.time;
            timestamp = now;
            this.nonce = nonce;
        }

        String signedText() {
            return String.join("\n", "DigiBankCommand/v1", id, action, asset,
                    receipt, Integer.toString(lat), Integer.toString(lon), Integer.toString(accuracy),
                    Long.toString(locatedAt), Long.toString(timestamp), nonce);
        }
    }

    final class Reply {
        transient int http;
        String code;
        String message;
        String role;
        String key;
        String keyId;
        String token;
        String receiptId;
        String actuator;
        String meter;
        String grid;
        String streetlight;
        long serverTime;
        long validUntil;
        int overrides;

        boolean accepted() { return http >= 200 && http < 300; }
    }
}

