package pro.sketchware.fragments.settings.mcp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.method.ScrollingMovementMethod;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Locale;

import pro.sketchware.R;
import pro.sketchware.databinding.FragmentSettingsMcpBinding;
import pro.sketchware.mcp.server.McpConfig;
import pro.sketchware.mcp.server.McpLog;
import pro.sketchware.mcp.server.McpServerController;
import pro.sketchware.mcp.server.McpService;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Settings screen for the embedded MCP server: toggles, network/token
 * configuration, client snippet and a live log.
 */
public class McpSettingsFragment extends Fragment {

    private static final long STATUS_REFRESH_INTERVAL_MS = 2000L;
    private static final int MAX_LOG_LINES = 200;
    private static final int MIN_TOKEN_LENGTH = 16;

    private final Handler statusHandler = new Handler(Looper.getMainLooper());
    private final Runnable statusTicker = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            refreshLogs();
            statusHandler.postDelayed(this, STATUS_REFRESH_INTERVAL_MS);
        }
    };

    private FragmentSettingsMcpBinding binding;
    private boolean updatingUi;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentSettingsMcpBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        setupToolbar();
        setupInsets();
        binding.mcpLog.setMovementMethod(new ScrollingMovementMethod());
        loadState();
        setupListeners();
        refreshEndpointHint();
        refreshStatus();
        refreshLogs();
    }

    @Override
    public void onResume() {
        super.onResume();
        statusHandler.post(statusTicker);
    }

    @Override
    public void onPause() {
        super.onPause();
        statusHandler.removeCallbacks(statusTicker);
    }

    @Override
    public void onDestroyView() {
        statusHandler.removeCallbacks(statusTicker);
        super.onDestroyView();
        binding = null;
    }

    private void setupToolbar() {
        binding.toolbar.setNavigationOnClickListener(v -> {
            if (requireActivity().getSupportFragmentManager().getBackStackEntryCount() > 0) {
                requireActivity().getSupportFragmentManager().popBackStack();
            } else {
                requireActivity().onBackPressed();
            }
        });
    }

    private void setupInsets() {
        View appBar = binding.appBarLayout;
        int aL = appBar.getPaddingLeft();
        int aT = appBar.getPaddingTop();
        int aR = appBar.getPaddingRight();
        int aB = appBar.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(appBar, (v, i) -> {
            Insets insets = i.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(aL + insets.left, aT + insets.top, aR + insets.right, aB);
            return i;
        });
        View content = binding.content;
        int left = content.getPaddingLeft(), top = content.getPaddingTop();
        int right = content.getPaddingRight(), bottom = content.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, i) -> {
            Insets insets = i.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(left, top, right, bottom + insets.bottom);
            return i;
        });
    }

    private void loadState() {
        McpConfig config = McpConfig.get(requireContext());
        updatingUi = true;
        binding.mcpEnabled.setChecked(config.isEnabled());
        binding.mcpPort.setText(String.valueOf(config.getPort()));
        binding.mcpBindLan.setChecked(config.isBindLan());
        binding.mcpToken.setText(config.getToken());
        binding.mcpAllowWrite.setChecked(config.isAllowWrite());
        binding.mcpAllowBuild.setChecked(config.isAllowBuild());
        binding.mcpRateLimit.setText(String.valueOf(config.getRateLimit()));
        updatingUi = false;
    }

    private void setupListeners() {
        binding.mcpEnabled.setOnCheckedChangeListener((button, isChecked) -> {
            if (updatingUi) {
                return;
            }
            McpConfig config = McpConfig.get(requireContext());
            if (isChecked) {
                if (!persistFields(true)) {
                    setUpdatingChecked(button, false);
                    return;
                }
                config.setEnabled(true);
                McpService.start(requireContext());
            } else {
                config.setEnabled(false);
                McpServerController.get().stop();
                McpService.stop(requireContext());
            }
            refreshEndpointHint();
            refreshStatus();
        });

        binding.mcpBindLan.setOnCheckedChangeListener((button, isChecked) -> {
            if (updatingUi) {
                return;
            }
            if (isChecked && textOf(binding.mcpToken).length() < MIN_TOKEN_LENGTH) {
                SketchwareUtil.toastError(getString(R.string.mcp_error_token_required));
                setUpdatingChecked(button, false);
                return;
            }
            McpConfig config = McpConfig.get(requireContext());
            config.setToken(textOf(binding.mcpToken));
            config.setBindLan(isChecked);
            refreshEndpointHint();
        });

        binding.mcpAllowWrite.setOnCheckedChangeListener((button, isChecked) -> {
            if (!updatingUi) {
                McpConfig.get(requireContext()).setAllowWrite(isChecked);
            }
        });

        binding.mcpAllowBuild.setOnCheckedChangeListener((button, isChecked) -> {
            if (!updatingUi) {
                McpConfig.get(requireContext()).setAllowBuild(isChecked);
            }
        });

        binding.mcpTokenGenerate.setOnClickListener(v -> binding.mcpToken.setText(generateToken()));

        binding.mcpApply.setOnClickListener(v -> {
            if (!persistFields(true)) {
                return;
            }
            McpConfig.get(requireContext()).setEnabled(true);
            setUpdatingChecked(binding.mcpEnabled, true);
            McpServerController.get().stop();
            McpService.stop(requireContext());
            McpService.start(requireContext());
            refreshEndpointHint();
            refreshStatus();
            SketchwareUtil.toast(getString(R.string.mcp_saved_restarted));
        });

        binding.mcpStop.setOnClickListener(v -> {
            McpConfig.get(requireContext()).setEnabled(false);
            McpServerController.get().stop();
            McpService.stop(requireContext());
            setUpdatingChecked(binding.mcpEnabled, false);
            refreshEndpointHint();
            refreshStatus();
            SketchwareUtil.toast(getString(R.string.mcp_stopped_toast));
        });

        binding.mcpLogClear.setOnClickListener(v -> {
            McpLog.clear();
            binding.mcpLog.setText(R.string.mcp_log_empty);
        });

        binding.mcpLogCopy.setOnClickListener(v -> {
            ClipboardManager clipboard =
                    (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) {
                return;
            }
            clipboard.setPrimaryClip(ClipData.newPlainText(
                    getString(R.string.mcp_logs_title), binding.mcpLog.getText()));
            SketchwareUtil.toast(getString(R.string.mcp_log_copied));
        });
    }

    /** Persists every editable field. Returns false (and optionally toasts) on invalid input. */
    private boolean persistFields(boolean showErrors) {
        McpConfig config = McpConfig.get(requireContext());

        int port = parsePositive(textOf(binding.mcpPort));
        if (port <= 0 || port > 65535) {
            if (showErrors) SketchwareUtil.toastError(getString(R.string.mcp_error_invalid_port));
            return false;
        }
        int rateLimit = parsePositive(textOf(binding.mcpRateLimit));
        if (rateLimit <= 0) {
            if (showErrors) SketchwareUtil.toastError(getString(R.string.mcp_error_invalid_rate_limit));
            return false;
        }
        String token = textOf(binding.mcpToken);
        boolean bindLan = binding.mcpBindLan.isChecked();
        if (bindLan && token.length() < MIN_TOKEN_LENGTH) {
            if (showErrors) SketchwareUtil.toastError(getString(R.string.mcp_error_token_required));
            return false;
        }

        config.setPort(port);
        config.setRateLimit(rateLimit);
        // Set the token before bind_lan so McpConfig never auto-rotates it.
        config.setToken(token);
        config.setBindLan(bindLan);
        config.setAllowWrite(binding.mcpAllowWrite.isChecked());
        config.setAllowBuild(binding.mcpAllowBuild.isChecked());
        return true;
    }

    private void refreshStatus() {
        if (binding == null) {
            return;
        }
        JsonObject status = McpServerController.get().statusJson();
        boolean running = status.has("running") && status.get("running").getAsBoolean();
        if (running) {
            int port = status.has("port")
                    ? status.get("port").getAsInt() : McpConfig.get(requireContext()).getPort();
            String address = status.has("address")
                    ? status.get("address").getAsString() : "127.0.0.1";
            int clients = status.has("clients") ? status.get("clients").getAsInt() : 0;
            binding.mcpStatus.setText(R.string.mcp_status_running);
            binding.mcpAddress.setText(getString(R.string.mcp_status_address, address, port));
            binding.mcpClients.setText(getString(R.string.mcp_status_clients, clients));
        } else {
            String lastError = McpConfig.get(requireContext()).getLastError();
            binding.mcpStatus.setText(R.string.mcp_status_stopped);
            binding.mcpAddress.setText(lastError.isEmpty()
                    ? getString(R.string.mcp_status_address_stopped)
                    : getString(R.string.mcp_status_error, lastError));
            binding.mcpClients.setText(getString(R.string.mcp_status_clients, 0));
        }
    }

    private void refreshLogs() {
        if (binding == null) {
            return;
        }
        String tail = McpLog.tail(MAX_LOG_LINES);
        CharSequence current = binding.mcpLog.getText();
        if (tail.contentEquals(current)) {
            return;
        }
        if (tail.isEmpty()) {
            binding.mcpLog.setText(R.string.mcp_log_empty);
            return;
        }
        binding.mcpLog.setText(tail);
        binding.mcpLog.post(() -> {
            if (binding == null) return;
            Layout layout = binding.mcpLog.getLayout();
            if (layout == null) return;
            int scrollAmount = layout.getLineTop(binding.mcpLog.getLineCount())
                    - binding.mcpLog.getHeight();
            if (scrollAmount > 0) binding.mcpLog.scrollTo(0, scrollAmount);
        });
    }

    private void refreshEndpointHint() {
        if (binding == null) {
            return;
        }
        McpConfig config = McpConfig.get(requireContext());
        String endpoint = "http://" + clientHost() + ":" + config.getPort() + "/mcp";

        JsonObject server = new JsonObject();
        server.addProperty("url", endpoint);
        String token = config.getToken();
        if (!token.isEmpty()) {
            JsonObject headers = new JsonObject();
            headers.addProperty("Authorization", "Bearer " + token);
            server.add("headers", headers);
        }
        JsonObject servers = new JsonObject();
        servers.add("sketchware-pro", server);
        JsonObject root = new JsonObject();
        root.add("mcpServers", servers);

        binding.mcpEndpointHint.setText(
                new GsonBuilder().setPrettyPrinting().create().toJson(root));
    }

    /** Host a client on the same device should connect to. */
    private String clientHost() {
        if (!McpConfig.get(requireContext()).isBindLan()) {
            return "127.0.0.1";
        }
        try {
            for (NetworkInterface networkInterface :
                    Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                    continue;
                }
                for (InetAddress address :
                        Collections.list(networkInterface.getInetAddresses())) {
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (SocketException ignored) {
            // Fall through to the placeholder below.
        }
        return getString(R.string.mcp_device_ip_placeholder);
    }

    private String generateToken() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder builder = new StringBuilder(32);
        for (byte value : bytes) {
            builder.append(String.format(Locale.US, "%02x", value));
        }
        return builder.toString();
    }

    private void setUpdatingChecked(CompoundButton button, boolean checked) {
        updatingUi = true;
        button.setChecked(checked);
        updatingUi = false;
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }

    private static int parsePositive(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
