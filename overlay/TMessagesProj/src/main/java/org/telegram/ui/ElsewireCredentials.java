package org.telegram.ui;

import android.app.Activity;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;

import androidx.annotation.RequiresApi;
import androidx.credentials.CreateCredentialResponse;
import androidx.credentials.CreatePublicKeyCredentialRequest;
import androidx.credentials.CreatePublicKeyCredentialResponse;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.GetPublicKeyCredentialOption;
import androidx.credentials.PublicKeyCredential;
import androidx.credentials.exceptions.CreateCredentialException;
import androidx.credentials.exceptions.GetCredentialException;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.util.function.Consumer;

final class ElsewireCredentials {
    @RequiresApi(28)
    static void passkey(Activity activity, boolean create, String options, CancellationSignal cancellation,
                        Consumer<String> callback) {
        CredentialManager manager = CredentialManager.create(activity);
        if (create) {
            manager.createCredentialAsync(activity, new CreatePublicKeyCredentialRequest(options), cancellation,
                    activity.getMainExecutor(), new CredentialManagerCallback<CreateCredentialResponse, CreateCredentialException>() {
                        @Override public void onResult(CreateCredentialResponse result) {
                            callback.accept(result instanceof CreatePublicKeyCredentialResponse key
                                    ? key.getRegistrationResponseJson() : null);
                        }

                        @Override public void onError(CreateCredentialException error) {
                            callback.accept(null);
                        }
                    });
        } else {
            GetCredentialRequest request = new GetCredentialRequest.Builder()
                    .addCredentialOption(new GetPublicKeyCredentialOption(options)).build();
            manager.getCredentialAsync(activity, request, cancellation, activity.getMainExecutor(),
                    new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                        @Override public void onResult(GetCredentialResponse result) {
                            callback.accept(result.getCredential() instanceof PublicKeyCredential key
                                    ? key.getAuthenticationResponseJson() : null);
                        }

                        @Override public void onError(GetCredentialException error) {
                            callback.accept(null);
                        }
                    });
        }
    }

    static Bitmap qr(String secret, String account) throws Exception {
        String uri = "otpauth://totp/Elsewire:" + Uri.encode(account) + "?secret=" + secret + "&issuer=Elsewire";
        BitMatrix code = new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 512, 512);
        int[] pixels = new int[code.getWidth() * code.getHeight()];
        for (int y = 0, i = 0; y < code.getHeight(); y++) {
            for (int x = 0; x < code.getWidth(); x++) pixels[i++] = code.get(x, y) ? 0xff000000 : 0xffffffff;
        }
        return Bitmap.createBitmap(pixels, code.getWidth(), code.getHeight(), Bitmap.Config.ARGB_8888);
    }
}
