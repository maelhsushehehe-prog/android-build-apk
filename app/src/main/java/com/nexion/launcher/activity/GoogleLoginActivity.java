package com.nexion.launcher.activity;

import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Html;
import android.util.Log;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.tasks.Task;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;
import com.nexion.launcher.data.PlayerAccountCloud;
import com.nexion.online.R;

/**
 * Tela de abertura do APK (launcher): visual do projeto "Google projeto"
 * adaptado a tela do jogador (paisagem, fullscreen).
 *
 * - Botao Google abre a selecao de conta do Google do aparelho;
 * - apos entrar, foto/nome/e-mail da conta aparecem no cartao (sem corte);
 * - personagens + nick sao salvos/restaurados na nuvem por e-mail
 *   (PlayerAccountCloud), sobrevivendo a desinstalacao;
 * - quem ja esta conectado ve o cartao da conta e o botao Jogar.
 */
public class GoogleLoginActivity extends AppCompatActivity {

    private static final String TAG = "GoogleLoginActivity";

    private GoogleSignInClient googleSignInClient;

    private LinearLayout layoutAccountCard;
    private LinearLayout btnGoogle;
    private LinearLayout btnEnter;
    private TextView btnLogout;
    private LinearLayout layoutTerms;
    private TextView tvSavedTip;
    private CheckBox checkTerms;
    private ProgressBar loginProgress;
    private TextView tvStatus;
    private TextView tvAccountName;
    private TextView tvAccountEmail;
    private TextView tvAvatarInitial;
    private ImageView ivAvatar;

    private ActivityResultLauncher<Intent> googleSignInLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTheme(R.style.Theme_AppCompat_Light_NoActionBar_FullScreen);
        setContentView(R.layout.activity_google_login);
        hideSystemUi();

        layoutAccountCard = findViewById(R.id.layout_account_card);
        btnGoogle = findViewById(R.id.btn_google);
        btnEnter = findViewById(R.id.btn_enter);
        btnLogout = findViewById(R.id.btn_logout);
        layoutTerms = findViewById(R.id.layout_terms);
        tvSavedTip = findViewById(R.id.tv_saved_tip);
        checkTerms = findViewById(R.id.checkTerms);
        loginProgress = findViewById(R.id.login_progress);
        tvStatus = findViewById(R.id.tv_login_status);
        tvAccountName = findViewById(R.id.tv_account_name);
        tvAccountEmail = findViewById(R.id.tv_account_email);
        tvAvatarInitial = findViewById(R.id.tv_avatar_initial);
        ivAvatar = findViewById(R.id.iv_avatar);

        TextView txtTerms = findViewById(R.id.txtTerms);
        txtTerms.setText(Html.fromHtml(getString(R.string.login_terms_html), Html.FROM_HTML_MODE_COMPACT));

        checkTerms.setOnCheckedChangeListener((button, checked) -> updateGoogleButtonState());

        googleSignInLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    setLoading(false);
                    if (result.getData() == null) {
                        setStatus("Login cancelado.");
                        return;
                    }
                    Task<GoogleSignInAccount> task =
                            GoogleSignIn.getSignedInAccountFromIntent(result.getData());
                    handleGoogleResult(task);
                });

        btnGoogle.setOnClickListener(v -> {
            if (!checkTerms.isChecked()) {
                Toast.makeText(this, "Marque os Termos para continuar.", Toast.LENGTH_SHORT).show();
                return;
            }
            startGoogleSignIn();
        });

        btnEnter.setOnClickListener(v -> enterGame());

        btnLogout.setOnClickListener(v -> signOut());

        // Veio do cartao da conta na tela inicial ("Trocar de conta"):
        // desconecta esta conta e volta para a tela de conexao.
        if (getIntent().getBooleanExtra("extra_sign_out", false)) {
            showLoggedOut();
            signOut();
            return;
        }

        // Sessao anterior ativa? Entra direto na tela principal apos sync.
        FirebaseUser user = PlayerAccountCloud.currentUser();
        if (user != null) {
            setLoading(true);
            setStatus("Atualizando sua conta salva...");
            PlayerAccountCloud.syncAfterLogin(this, user, new PlayerAccountCloud.SyncCallback() {
                @Override public void onSynced() {
                    setLoading(false);
                    enterGame();
                }
                @Override public void onError(String message) {
                    setLoading(false);
                    Toast.makeText(GoogleLoginActivity.this,
                            "Conta conectada, mas sem internet para atualizar. Entrando mesmo assim.",
                            Toast.LENGTH_SHORT).show();
                    enterGame();
                }
            });
        } else {
            showLoggedOut();
        }
    }

    // ─── Google Sign-In ───────────────────────────────────────────────────────

    private GoogleSignInClient googleClient() {
        if (googleSignInClient == null) {
            GoogleSignInOptions options = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                    .requestIdToken(getString(R.string.nexion_web_client_id))
                    .requestEmail()
                    .requestProfile()
                    .build();
            googleSignInClient = GoogleSignIn.getClient(this, options);
        }
        return googleSignInClient;
    }

    private void startGoogleSignIn() {
        setLoading(true);
        setStatus("Abrindo a selecao de conta Google...");
        try {
            googleSignInLauncher.launch(googleClient().getSignInIntent());
        } catch (Exception e) {
            setLoading(false);
            setStatus("Nao foi possivel abrir o login Google neste aparelho.");
            Log.e(TAG, "startGoogleSignIn falhou", e);
        }
    }

    private void handleGoogleResult(Task<GoogleSignInAccount> completedTask) {
        try {
            GoogleSignInAccount account = completedTask.getResult(ApiException.class);
            if (account == null || account.getIdToken() == null) {
                setStatus("O Google nao retornou a conta. Tente de novo.");
                return;
            }
            setLoading(true);
            setStatus("Conectando sua conta...");
            AuthCredential credential = GoogleAuthProvider.getCredential(account.getIdToken(), null);
            FirebaseAuth.getInstance().signInWithCredential(credential)
                    .addOnCompleteListener(this, task -> {
                        if (task.isSuccessful()) {
                            FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
                            setStatus("Conectado! Restaurando sua conta e entrando...");
                            // Ao conectar, entra direto na tela inicial assim que a
                            // sincronizacao termina (restaura personagens/nick antes
                            // de abrir o jogo). Se a rede falhar, entra mesmo assim.
                            PlayerAccountCloud.syncAfterLogin(this, user, new PlayerAccountCloud.SyncCallback() {
                                @Override public void onSynced() {
                                    setLoading(false);
                                    enterGame();
                                }
                                @Override public void onError(String message) {
                                    setLoading(false);
                                    Toast.makeText(GoogleLoginActivity.this,
                                            "Conta conectada, mas sem internet para salvar/restaurar agora.",
                                            Toast.LENGTH_SHORT).show();
                                    enterGame();
                                }
                            });
                        } else {
                            setLoading(false);
                            String detail = "";
                            if (task.getException() instanceof com.google.firebase.auth.FirebaseAuthException) {
                                detail = ((com.google.firebase.auth.FirebaseAuthException) task.getException()).getErrorCode() + " - ";
                            }
                            String msg = task.getException() != null ? task.getException().getMessage() : "";
                            setStatus("Erro ao conectar (" + detail + msg + ")");
                            Log.e(TAG, "signInWithCredential falhou", task.getException());
                        }
                    });
        } catch (ApiException e) {
            setLoading(false);
            int code = e.getStatusCode();
            Log.w(TAG, "Google sign-in result code=" + code, e);
            if (code == GoogleSignInStatusCodes.SIGN_IN_CANCELLED) {
                setStatus("Login cancelado.");
            } else if (code == GoogleSignInStatusCodes.DEVELOPER_ERROR) {
                setStatus("Login Google ainda nao configurado no Firebase deste app (SHA-1). Veja README_GOOGLE_LOGIN.md.");
            } else if (code == GoogleSignInStatusCodes.NETWORK_ERROR) {
                setStatus("Sem internet para entrar com o Google. Verifique a rede e tente de novo.");
            } else {
                setStatus("Erro ao entrar com o Google (codigo " + code + "). Tente de novo.");
            }
        }
    }

    private void signOut() {
        setLoading(true);
        setStatus("Desconectando...");
        PlayerAccountCloud.forgetSession(this);
        try {
            FirebaseAuth.getInstance().signOut();
        } catch (Exception ignored) {
        }
        try {
            googleClient().signOut().addOnCompleteListener(this, t -> {
                setLoading(false);
                showLoggedOut();
                setStatus("Conta desconectada deste aparelho. Seus dados continuam salvos nela.");
            });
        } catch (Exception e) {
            setLoading(false);
            showLoggedOut();
        }
    }

    // ─── UI estados ───────────────────────────────────────────────────────────

    private void showLoggedOut() {
        layoutAccountCard.setVisibility(View.GONE);
        btnEnter.setVisibility(View.GONE);
        btnLogout.setVisibility(View.GONE);
        btnGoogle.setVisibility(View.VISIBLE);
        layoutTerms.setVisibility(View.VISIBLE);
        tvSavedTip.setVisibility(View.VISIBLE);
        updateGoogleButtonState();
    }

    private void showLoggedIn(@Nullable FirebaseUser user, @Nullable GoogleSignInAccount googleAccount,
                              boolean fromFreshLogin) {
        String name = firstNonEmpty(
                user != null ? user.getDisplayName() : null,
                googleAccount != null ? googleAccount.getDisplayName() : null);
        String email = firstNonEmpty(
                user != null ? user.getEmail() : null,
                googleAccount != null ? googleAccount.getEmail() : null);
        String photo = null;
        if (user != null && user.getPhotoUrl() != null) photo = user.getPhotoUrl().toString();
        if ((photo == null || photo.isEmpty()) && googleAccount != null && googleAccount.getPhotoUrl() != null) {
            photo = googleAccount.getPhotoUrl().toString();
        }
        if (name == null && email != null && email.contains("@")) {
            name = email.substring(0, email.indexOf('@'));
        }

        tvAccountName.setText(name != null ? name : "Jogador");
        tvAccountEmail.setText(email != null ? email : "");
        tvAvatarInitial.setText(initialOf(name, email));

        ivAvatar.setVisibility(View.GONE);
        tvAvatarInitial.setVisibility(View.VISIBLE);
        if (photo != null && !photo.isEmpty()) {
            Glide.with(this)
                    .load(photo)
                    .circleCrop()
                    .listener(new RequestListener<Drawable>() {
                        @Override
                        public boolean onLoadFailed(@Nullable GlideException e, Object model,
                                                    Target<Drawable> target, boolean isFirstResource) {
                            ivAvatar.setVisibility(View.GONE);
                            tvAvatarInitial.setVisibility(View.VISIBLE);
                            return false;
                        }
                        @Override
                        public boolean onResourceReady(Drawable resource, Object model,
                                                       Target<Drawable> target, DataSource dataSource,
                                                       boolean isFirstResource) {
                            tvAvatarInitial.setVisibility(View.GONE);
                            ivAvatar.setVisibility(View.VISIBLE);
                            return false;
                        }
                    })
                    .into(ivAvatar);
        }

        layoutAccountCard.setVisibility(View.VISIBLE);
        btnGoogle.setVisibility(View.GONE);
        layoutTerms.setVisibility(View.GONE);
        tvSavedTip.setVisibility(View.VISIBLE);
        btnEnter.setVisibility(View.VISIBLE);
        btnLogout.setVisibility(View.VISIBLE);
    }

    private void updateGoogleButtonState() {
        boolean checked = checkTerms.isChecked();
        btnGoogle.setEnabled(checked);
        btnGoogle.setAlpha(checked ? 1f : 0.45f);
    }

    private void setLoading(boolean loading) {
        loginProgress.setVisibility(loading ? View.VISIBLE : View.GONE);
        btnGoogle.setEnabled(!loading && checkTerms.isChecked());
        btnEnter.setEnabled(!loading);
    }

    private void setStatus(String text) {
        tvStatus.setText(text != null ? text : "");
        tvStatus.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void enterGame() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        finish();
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        if (b != null && !b.trim().isEmpty()) return b.trim();
        return null;
    }

    private static String initialOf(@Nullable String name, @Nullable String email) {
        String source = firstNonEmpty(name, email);
        if (source == null || source.isEmpty()) return "?";
        return source.substring(0, 1).toUpperCase();
    }

    // ─── Fullscreen imersivo (igual as outras telas do player) ───────────────

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }
}
