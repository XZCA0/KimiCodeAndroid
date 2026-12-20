package com.kimicode.mobile;

import android.app.Activity;
import android.os.Bundle;
import android.util.Base64;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Kimi Code 扩展管理：在 Ubuntu rootfs 中维护 mcp.json 与 SKILL.md */
public class KimiExtActivity extends BaseActivity {

    private ScrollView panelMcp;
    private ScrollView panelSkills;
    private TextView tvMcpOutput;
    private TextView tvSkillsOutput;
    private EditText etMcpName, etMcpCommand, etMcpArgs;
    private EditText etSkillName, etSkillContent;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kimi_ext);

        panelMcp = findViewById(R.id.panelMcp);
        panelSkills = findViewById(R.id.panelSkills);
        tvMcpOutput = findViewById(R.id.tvMcpOutput);
        tvSkillsOutput = findViewById(R.id.tvSkillsOutput);
        etMcpName = findViewById(R.id.etMcpName);
        etMcpCommand = findViewById(R.id.etMcpCommand);
        etMcpArgs = findViewById(R.id.etMcpArgs);
        etSkillName = findViewById(R.id.etSkillName);
        etSkillContent = findViewById(R.id.etSkillContent);

        ((Button) findViewById(R.id.btnBack)).setOnClickListener(v -> finish());
        ((Button) findViewById(R.id.btnTabMcp)).setOnClickListener(v -> switchTab(true));
        ((Button) findViewById(R.id.btnTabSkills)).setOnClickListener(v -> switchTab(false));

        ((Button) findViewById(R.id.btnAddMcp)).setOnClickListener(v -> addMcp());
        ((Button) findViewById(R.id.btnViewConfig)).setOnClickListener(v ->
                UbuntuRunner.run(this, "cat /root/.kimi-code/mcp.json 2>/dev/null || echo '(暂无 mcp.json)'",
                        (exit, out, err) -> tvMcpOutput.setText(exit == 0 ? out : err)));

        ((Button) findViewById(R.id.btnSaveSkill)).setOnClickListener(v -> saveSkill());
        ((Button) findViewById(R.id.btnListSkills)).setOnClickListener(v ->
                UbuntuRunner.run(this, "find /root/.kimi-code/skills -name '*.md' 2>/dev/null | head -50 || true",
                        (exit, out, err) -> tvSkillsOutput.setText(out.trim().isEmpty() ? "(暂无技能)" : out)));
    }

    private void switchTab(boolean mcp) {
        panelMcp.setVisibility(mcp ? View.VISIBLE : View.GONE);
        panelSkills.setVisibility(mcp ? View.GONE : View.VISIBLE);
    }

    private void writeShare(String name, String content) throws Exception {
        File f = new File(UbuntuRunner.share(this), name);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void addMcp() {
        String name = etMcpName.getText().toString().trim();
        String cmd = etMcpCommand.getText().toString().trim();
        String argsText = etMcpArgs.getText().toString().trim();
        if (name.isEmpty() || cmd.isEmpty()) {
            Toast.makeText(this, "请填写名称与启动命令", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            JSONArray args = new JSONArray();
            if (!argsText.isEmpty()) for (String a : argsText.split("\\s+")) args.put(a);
            JSONObject server = new JSONObject();
            server.put("command", cmd);
            server.put("args", args);
            JSONObject payload = new JSONObject();
            payload.put("name", name);
            payload.put("server", server);

            String b64 = Base64.encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            writeShare("mcp_add.b64", b64);

            String nodeScript =
                    "const fs=require(\"fs\");" +
                    "const p=\"/root/.kimi-code/mcp.json\";" +
                    "let o={mcpServers:{}};" +
                    "try{o=JSON.parse(fs.readFileSync(p,\"utf8\"));if(!o.mcpServers)o.mcpServers={};}catch(e){}" +
                    "const a=JSON.parse(fs.readFileSync(\"/kimi-share/mcp_add.json\",\"utf8\"));" +
                    "o.mcpServers[a.name]=a.server;" +
                    "fs.mkdirSync(\"/root/.kimi-code\",{recursive:true});" +
                    "fs.writeFileSync(p,JSON.stringify(o,null,2));" +
                    "console.log(\"OK\");";

            String command =
                    "base64 -d /kimi-share/mcp_add.b64 > /kimi-share/mcp_add.json\n" +
                    "node -e '" + nodeScript + "'\n" +
                    "cat /root/.kimi-code/mcp.json\n";

            tvMcpOutput.setText("正在写入 mcp.json…");
            UbuntuRunner.run(this, command, (exit, out, err) -> {
                if (exit == 0) {
                    tvMcpOutput.setText("已添加 MCP Server：" + name + "\n\n" + out);
                    Toast.makeText(this, "MCP 已添加，新会话生效", Toast.LENGTH_SHORT).show();
                } else {
                    tvMcpOutput.setText("写入失败：" + err);
                }
            });
        } catch (Exception e) {
            tvMcpOutput.setText("生成配置失败：" + e.getMessage());
        }
    }

    private void saveSkill() {
        String name = etSkillName.getText().toString().trim().replaceAll("[^a-zA-Z0-9_-]", "_");
        String content = etSkillContent.getText().toString();
        if (name.isEmpty() || content.trim().isEmpty()) {
            Toast.makeText(this, "请填写技能名称与内容", Toast.LENGTH_SHORT).show();
            return;
        }
        String full = content.startsWith("---") ? content :
                "---\nname: " + name + "\ndescription: " + name + " skill created by KimiCode Mobile\n---\n\n" + content;
        try {
            writeShare("skill.b64", Base64.encodeToString(full.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        } catch (Exception e) {
            tvSkillsOutput.setText("写入失败：" + e.getMessage());
            return;
        }
        String command =
                "mkdir -p /root/.kimi-code/skills/" + name + "\n" +
                "base64 -d /kimi-share/skill.b64 > /root/.kimi-code/skills/" + name + "/SKILL.md\n" +
                "echo saved\n";
        tvSkillsOutput.setText("正在保存技能…");
        UbuntuRunner.run(this, command, (exit, out, err) -> {
            if (exit == 0) {
                tvSkillsOutput.setText("已保存技能：" + name + "\n新会话中可通过 /skill:" + name + " 调用");
                Toast.makeText(this, "技能已保存", Toast.LENGTH_SHORT).show();
            } else {
                tvSkillsOutput.setText("保存失败：" + err);
            }
        });
    }
}
