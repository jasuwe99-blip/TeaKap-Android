package com.teakap.orders;
import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import java.nio.charset.StandardCharsets;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

final class DeviceSession {
    // Public anon key only. Privileged access requires a revocable account session.
    static final String PUBLIC_KEY="eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImpmbXhxb2trenlydGh0cHhnYWtsIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTYzNDk1NTMsImV4cCI6MjExMTkyNTU1M30.Q9LPJCHnm8WvpnkXg2zvtI1bUypMt-OJ6VWWE-Ft5Po";
    private static final String ALIAS="teakap_device_session_v1";
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("teakap_private_device",Context.MODE_PRIVATE);}
    private static SecretKey key(boolean create)throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(ALIAS))return (SecretKey)ks.getKey(ALIAS,null);
        if(!create)throw new IllegalStateException("No device key");
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    static synchronized void save(Context c,String token,String role)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key(true));
        byte[] encoded=cipher.doFinal(new JSONObject().put("token",token).put("role",role).toString().getBytes(StandardCharsets.UTF_8));
        if(!prefs(c).edit().putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)).putString("session",Base64.encodeToString(encoded,Base64.NO_WRAP)).commit())throw new IllegalStateException("Unable to save session");
    }
    static synchronized JSONObject load(Context c){
        String session=prefs(c).getString("session",""),iv=prefs(c).getString("iv","");
        if(session.isEmpty()||iv.isEmpty())return new JSONObject();
        try{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)));
            return new JSONObject(new String(cipher.doFinal(Base64.decode(session,Base64.NO_WRAP)),StandardCharsets.UTF_8));
        }catch(Exception e){return new JSONObject();}
    }
    static synchronized void clearIfMatches(Context c,String token){
        if(token.equals(load(c).optString("token")))prefs(c).edit().clear().commit();
    }
}
