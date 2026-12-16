/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.mina.claudesessions.session.ClaudeSessionManager
import dev.mina.claudesessions.ui.disableHtml
import java.awt.BorderLayout
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel
import javax.swing.SwingUtilities

class ClaudeSessionsConfigurable(private val project: Project) : SearchableConfigurable {

    // Header & View
    private var headerDensityCombo: ComboBox<HeaderDensity>? = null
    private var showSubtitleCheck: JBCheckBox? = null
    private var showElapsedCheck: JBCheckBox? = null
    private var showToolWindowBadgeCheck: JBCheckBox? = null

    // Behavior & Alerts
    private var confirmCloseRunningCheck: JBCheckBox? = null
    private var autoStartFirstCheck: JBCheckBox? = null
    private var notifyOnAttentionCheck: JBCheckBox? = null

    // Claude CLI & Terminal
    private var executableField: TextFieldWithBrowseButton? = null
    private val detectGeneration = AtomicLong(0)
    private var detectedPathLabel: JBLabel? = null
    private var extraArgsField: JBTextField? = null
    private var workingDirField: TextFieldWithBrowseButton? = null
    private var envVarsField: JBTextField? = null
    private var fontSizeSpinner: JSpinner? = null
    private var cursorShapeCombo: ComboBox<TerminalCursorOption>? = null
    private var copyOnSelectCheck: JBCheckBox? = null
    private var audibleBellCheck: JBCheckBox? = null
    private var scrollbackSpinner: JSpinner? = null

    override fun getId(): String = "dev.mina.claudesessions.settings"

    override fun getDisplayName(): String = "Claude Sessions"

    override fun createComponent(): JComponent {
        val densityBox = ComboBox(HeaderDensity.entries.toTypedArray())
        val subtitleBox = JBCheckBox("Show live status subtitle under session title")
        val elapsedBox = JBCheckBox("Show elapsed duration / last activity time")
        val badgeBox = JBCheckBox("Show colored status dot on collapsed tool window icon")

        val confirmCloseBox = JBCheckBox("Ask for confirmation before closing a running session")
        val autoStartBox = JBCheckBox("Automatically start a session when opening an empty tool window")
        val notifyBox = JBCheckBox("Show IDE notification when a background session needs attention")

        val execField = TextFieldWithBrowseButton()
        execField.addActionListener {
            val descriptor = FileChooserDescriptor(true, false, false, false, false, false)
                .withTitle("Select Claude CLI Executable")
                .withDescription("Choose the claude CLI binary used to launch sessions.")
            val selected = FileChooser.chooseFile(descriptor, project, null)
            if (selected != null) {
                execField.text = selected.path
                updateDetectedHint(selected.path)
            }
        }

        val detectedLabel = JBLabel().apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
            foreground = UIUtil.getContextHelpForeground()
        }

        val argsField = JBTextField().apply {
            emptyText.text = "e.g. --model sonnet --permission-mode acceptEdits"
        }

        val workDirField = TextFieldWithBrowseButton()
        workDirField.addActionListener {
            val descriptor = FileChooserDescriptor(false, true, false, false, false, false)
                .withTitle("Select Default Working Directory")
                .withDescription("Leave blank to use the current project root.")
            val selected = FileChooser.chooseFile(descriptor, project, null)
            if (selected != null) {
                workDirField.text = selected.path
            }
        }

        val envField = JBTextField().apply {
            emptyText.text = "e.g. ANTHROPIC_LOG=debug; NODE_OPTIONS=--max-old-space-size=4096"
        }

        val fontSpinner = JSpinner(SpinnerNumberModel(0, 0, ClaudeSessionsSettings.MAX_FONT_SIZE, 1))
        val cursorBox = ComboBox(TerminalCursorOption.entries.toTypedArray())
        val copyBox = JBCheckBox("Copy text to clipboard on selection")
        val bellBox = JBCheckBox("Audible terminal bell")
        val scrollSpinner = JSpinner(
            SpinnerNumberModel(
                ClaudeSessionsSettings.DEFAULT_SCROLLBACK_LINES,
                ClaudeSessionsSettings.MIN_SCROLLBACK_LINES,
                ClaudeSessionsSettings.MAX_SCROLLBACK_LINES,
                500
            )
        )

        headerDensityCombo = densityBox
        showSubtitleCheck = subtitleBox
        showElapsedCheck = elapsedBox
        showToolWindowBadgeCheck = badgeBox

        confirmCloseRunningCheck = confirmCloseBox
        autoStartFirstCheck = autoStartBox
        notifyOnAttentionCheck = notifyBox

        executableField = execField
        detectedPathLabel = detectedLabel
        extraArgsField = argsField
        workingDirField = workDirField
        envVarsField = envField
        fontSizeSpinner = fontSpinner
        cursorShapeCombo = cursorBox
        copyOnSelectCheck = copyBox
        audibleBellCheck = bellBox
        scrollbackSpinner = scrollSpinner

        reset()

        val form = FormBuilder.createFormBuilder()
            .addComponent(TitledSeparator("Header & View"))
            .addLabeledComponent("Header density:", densityBox, 4, false)
            .addComponent(subtitleBox, 2)
            .addComponent(elapsedBox, 2)
            .addComponent(badgeBox, 2)

            .addComponent(TitledSeparator("Behavior & Alerts"), 10)
            .addComponent(confirmCloseBox, 4)
            .addComponent(autoStartBox, 2)
            .addComponent(notifyBox, 2)

            .addComponent(TitledSeparator("Claude CLI"), 10)
            .addLabeledComponent("Claude CLI path (blank = auto-detect):", execField, 4, false)
            .addComponentToRightColumn(detectedLabel, 2)
            .addLabeledComponent("Extra CLI arguments:", argsField, 6, false)
            .addLabeledComponent("Working directory (blank = project root):", workDirField, 6, false)
            .addLabeledComponent("Environment variables (KEY=VALUE; ...):", envField, 6, false)
            .addComponentToRightColumn(
                JBLabel("Stored locally in .idea/workspace.xml (plaintext, gitignored). Avoid placing long-lived API secrets here.").apply {
                    font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
                    foreground = UIUtil.getContextHelpForeground()
                },
                2
            )

            .addComponent(TitledSeparator("Terminal"), 10)
            .addLabeledComponent("Font size override (0 = follow IDE terminal):", fontSpinner, 4, false)
            .addLabeledComponent("Cursor shape:", cursorBox, 6, false)
            .addLabeledComponent("Scrollback buffer lines:", scrollSpinner, 6, false)
            .addComponent(copyBox, 4)
            .addComponent(bellBox, 2)
            .addComponentToRightColumn(
                JBLabel("Terminal font, cursor, and scrollback changes apply to new or restarted sessions.").apply {
                    font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
                    foreground = UIUtil.getContextHelpForeground()
                },
                4
            )
            .addComponentFillVertically(JPanel(), 0)
            .panel

        return JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8)
            add(form, BorderLayout.NORTH)
        }
    }

    private fun updateDetectedHint(configuredPath: String) {
        val label = detectedPathLabel?.disableHtml() ?: return
        val gen = detectGeneration.incrementAndGet()
        label.text = "Detecting Claude CLI..."
        AppExecutorUtil.getAppExecutorService().execute {
            val resolution = ClaudeCliLocator.resolve(configuredPath = configuredPath)
            val text = if (resolution.executablePath != null) {
                "Resolved: ${resolution.executablePath}"
            } else {
                "Claude CLI not found. Install Claude Code or specify its full path above."
            }
            val updateUi = {
                if (detectGeneration.get() == gen && detectedPathLabel === label) {
                    label.text = text
                }
            }
            val app = ApplicationManager.getApplication()
            if (app != null) {
                app.invokeLater(updateUi)
            } else {
                SwingUtilities.invokeLater(updateUi)
            }
        }
    }

    override fun isModified(): Boolean {
        val settings = ClaudeSessionsSettings.getInstance(project)
        val density = headerDensityCombo?.selectedItem as? HeaderDensity ?: return false
        val cursor = cursorShapeCombo?.selectedItem as? TerminalCursorOption ?: return false
        val fontSize = (fontSizeSpinner?.value as? Number)?.toInt() ?: 0
        val scrollback = (scrollbackSpinner?.value as? Number)?.toInt() ?: ClaudeSessionsSettings.DEFAULT_SCROLLBACK_LINES

        return density != settings.headerDensity ||
            showSubtitleCheck?.isSelected != settings.showStatusSubtitle ||
            showElapsedCheck?.isSelected != settings.showElapsedTime ||
            showToolWindowBadgeCheck?.isSelected != settings.showToolWindowBadge ||
            confirmCloseRunningCheck?.isSelected != settings.confirmCloseRunning ||
            autoStartFirstCheck?.isSelected != settings.autoStartFirstSession ||
            notifyOnAttentionCheck?.isSelected != settings.notifyOnAttention ||
            (executableField?.text?.trim() ?: "") != settings.claudeExecutablePath ||
            (extraArgsField?.text?.trim() ?: "") != settings.extraArguments ||
            (workingDirField?.text?.trim() ?: "") != settings.workingDirectory ||
            (envVarsField?.text?.trim() ?: "") != settings.environmentVariables ||
            ClaudeSessionsSettings.clampFontSize(fontSize) != settings.fontSizeOverride ||
            cursor != settings.cursorShape ||
            copyOnSelectCheck?.isSelected != settings.copyOnSelection ||
            audibleBellCheck?.isSelected != settings.audibleBell ||
            ClaudeSessionsSettings.clampScrollback(scrollback) != settings.scrollbackLines
    }

    @Throws(ConfigurationException::class)
    override fun apply() {
        val execText = executableField?.text?.trim() ?: ""
        val argsText = extraArgsField?.text?.trim() ?: ""
        val workDirText = workingDirField?.text?.trim() ?: ""
        validateInputs(execText, argsText, workDirText)

        val settings = ClaudeSessionsSettings.getInstance(project)
        settings.headerDensity = (headerDensityCombo?.selectedItem as? HeaderDensity) ?: HeaderDensity.COMFORTABLE
        settings.showStatusSubtitle = showSubtitleCheck?.isSelected ?: true
        settings.showElapsedTime = showElapsedCheck?.isSelected ?: true
        settings.showToolWindowBadge = showToolWindowBadgeCheck?.isSelected ?: true

        settings.confirmCloseRunning = confirmCloseRunningCheck?.isSelected ?: true
        settings.autoStartFirstSession = autoStartFirstCheck?.isSelected ?: false
        settings.notifyOnAttention = notifyOnAttentionCheck?.isSelected ?: false

        settings.claudeExecutablePath = execText
        settings.extraArguments = argsText
        settings.workingDirectory = workDirText
        settings.environmentVariables = envVarsField?.text?.trim() ?: ""
        settings.fontSizeOverride = (fontSizeSpinner?.value as? Number)?.toInt() ?: 0
        settings.cursorShape = (cursorShapeCombo?.selectedItem as? TerminalCursorOption) ?: TerminalCursorOption.BLOCK
        settings.copyOnSelection = copyOnSelectCheck?.isSelected ?: false
        settings.audibleBell = audibleBellCheck?.isSelected ?: false
        settings.scrollbackLines = (scrollbackSpinner?.value as? Number)?.toInt()
            ?: ClaudeSessionsSettings.DEFAULT_SCROLLBACK_LINES

        updateDetectedHint(execText)
        ClaudeSessionManager.getInstance(project).notifySettingsChanged()
    }

    @Throws(ConfigurationException::class)
    private fun validateInputs(execText: String, argsText: String, workDirText: String) {
        val userHome = System.getProperty("user.home", "")
        if (execText.isNotEmpty()) {
            val expanded = ClaudeCliLocator.expandTilde(execText, userHome)
            val path = runCatching { Path.of(expanded) }.getOrNull()
            if (path == null || !path.isAbsolute || !Files.isRegularFile(path)) {
                throw ConfigurationException("Claude CLI path must be an absolute path to an existing executable file.")
            }
        }
        if (workDirText.isNotEmpty()) {
            val expanded = ClaudeCliLocator.expandTilde(workDirText, userHome)
            val path = runCatching { Path.of(expanded) }.getOrNull()
            if (path == null || !path.isAbsolute || !Files.isDirectory(path)) {
                throw ConfigurationException("Working directory must be an absolute path to an existing directory.")
            }
        }
        if (hasUnclosedQuote(argsText)) {
            throw ConfigurationException("Extra CLI arguments contain an unclosed quote.")
        }
    }

    private fun hasUnclosedQuote(input: String): Boolean {
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch == '\\' && !inSingle && i + 1 < input.length -> i += 2
                ch == '\'' && !inDouble -> { inSingle = !inSingle; i++ }
                ch == '"' && !inSingle -> { inDouble = !inDouble; i++ }
                else -> i++
            }
        }
        return inSingle || inDouble
    }

    override fun reset() {
        val settings = ClaudeSessionsSettings.getInstance(project)
        headerDensityCombo?.selectedItem = settings.headerDensity
        showSubtitleCheck?.isSelected = settings.showStatusSubtitle
        showElapsedCheck?.isSelected = settings.showElapsedTime
        showToolWindowBadgeCheck?.isSelected = settings.showToolWindowBadge

        confirmCloseRunningCheck?.isSelected = settings.confirmCloseRunning
        autoStartFirstCheck?.isSelected = settings.autoStartFirstSession
        notifyOnAttentionCheck?.isSelected = settings.notifyOnAttention

        executableField?.text = settings.claudeExecutablePath
        extraArgsField?.text = settings.extraArguments
        workingDirField?.text = settings.workingDirectory
        envVarsField?.text = settings.environmentVariables
        fontSizeSpinner?.value = settings.fontSizeOverride
        cursorShapeCombo?.selectedItem = settings.cursorShape
        copyOnSelectCheck?.isSelected = settings.copyOnSelection
        audibleBellCheck?.isSelected = settings.audibleBell
        scrollbackSpinner?.value = settings.scrollbackLines

        updateDetectedHint(settings.claudeExecutablePath)
    }

    override fun disposeUIResources() {
        headerDensityCombo = null
        showSubtitleCheck = null
        showElapsedCheck = null
        showToolWindowBadgeCheck = null
        confirmCloseRunningCheck = null
        autoStartFirstCheck = null
        notifyOnAttentionCheck = null
        executableField = null
        detectedPathLabel = null
        extraArgsField = null
        workingDirField = null
        envVarsField = null
        fontSizeSpinner = null
        cursorShapeCombo = null
        copyOnSelectCheck = null
        audibleBellCheck = null
        scrollbackSpinner = null
    }
}
