' Starts a FastMPJ daemon on a machine through WMI. The WMI bootstrap method of the Java runtime runs it
' as "cscript fmpjd.vbs /Command:... /Class:... /Hostname:...", and it can also be run by hand:
'   /Command:   java command (default: %JAVA_HOME%\bin\java, or java if JAVA_HOME is not set)
'   /Class:     class to run followed by its arguments (default: es.udc.gac.fastmpj.runtime.FMPJ daemon)
'   /Hostname:  machine where the daemon is started (default: the local machine)
' It prints nothing if the process was created. Otherwise it prints the reason and exits with the error
' code of Win32_Process.Create (or 1 if WMI cannot be reached), which is what the runtime checks.
'
' The paths of FMPJ_HOME and the daemon options are read from this machine and used on the target one,
' so FastMPJ must be installed in the same directory on all of them.

Option Explicit

Dim WshShell, fso
Set WshShell = WScript.CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")

' The process environment comes first: fmpj-env.bat sets FMPJ_HOME there when the user did not define it.
Function GetEnv(name)
	Dim scope, value
	For Each scope In Array("Process", "User", "System")
		value = WshShell.Environment(scope)(name)
		If value <> "" Then
			GetEnv = value
			Exit Function
		End If
	Next
	GetEnv = ""
End Function

' Value of the last definition of a key in a Java properties file (separated by = or :), or Empty if the
' key is not defined. This is the same rule as in fmpj-env.bat and fmpj-env.sh.
Function GetProperty(file, key)
	Dim stream, line, pos, sep
	GetProperty = Empty
	If Not fso.FileExists(file) Then Exit Function
	Set stream = fso.OpenTextFile(file, 1)
	Do Until stream.AtEndOfStream
		line = Trim(stream.ReadLine())
		If Left(line, 1) <> "#" And Left(line, 1) <> "!" Then
			pos = InStr(line, "=")
			sep = InStr(line, ":")
			If sep > 0 And (pos = 0 Or sep < pos) Then pos = sep
			If pos > 0 Then
				If Trim(Left(line, pos - 1)) = key Then GetProperty = Trim(Mid(line, pos + 1))
			End If
		End If
	Loop
	stream.Close
End Function

Dim fmpj_home, java_home, jvm_opts
fmpj_home = GetEnv("FMPJ_HOME")
If fmpj_home = "" Then
	' This script is in the bin directory of the installation.
	fmpj_home = fso.GetParentFolderName(fso.GetParentFolderName(WScript.ScriptFullName))
End If
java_home = GetEnv("JAVA_HOME")

jvm_opts = GetProperty(fmpj_home & "\conf\runtime.properties", "fmpjDaemonJvmOpts")
If IsEmpty(jvm_opts) Then jvm_opts = "-Xms64M -Xmx512M"

Dim quote, java_classpath, java_ld_path
quote = Chr(34)

' jhwloc is only needed for CPU binding, so a missing jar is not an error.
java_classpath = fmpj_home & "\lib\runtime.jar;" & fmpj_home & "\lib\mpj.jar"
If fso.FileExists(fmpj_home & "\lib\jhwloc.jar") Then java_classpath = java_classpath & ";" & fmpj_home & "\lib\jhwloc.jar"
java_classpath = "-cp " & quote & java_classpath & quote
' No backslash before the closing quote: Windows would read \" as a literal quote.
java_ld_path = quote & "-Djava.library.path=" & fmpj_home & "\lib" & quote

Dim namedArguments, java_command, java_class, machine
Set namedArguments = WScript.Arguments.Named

If namedArguments.Exists("Command") Then
	java_command = namedArguments.Item("Command")
	' The runtime passes the path without quotes, which a directory with spaces breaks.
	If InStr(java_command, " ") > 0 And Left(java_command, 1) <> quote Then java_command = quote & java_command & quote
ElseIf java_home = "" Then
	java_command = "java"
Else
	java_command = quote & java_home & "\bin\java" & quote
End If

If namedArguments.Exists("Class") Then
	java_class = namedArguments.Item("Class")
Else
	java_class = "es.udc.gac.fastmpj.runtime.FMPJ daemon"
End If

If namedArguments.Exists("Hostname") Then
	machine = namedArguments.Item("Hostname")
Else
	' This means the local machine
	machine = "."
End If

' A process created through WMI does not inherit this environment, and the runtime reads FMPJ_HOME (and
' JAVA_HOME, to start the applications) from it, so cmd sets them before running java. A missing java
' would not make Create fail anymore, hence the explicit check when the path is known.
If InStr(java_command, "\") > 0 Then
	If Not fso.FileExists(Replace(java_command, quote, "") & ".exe") Then
		WScript.Echo "java not found (" & Replace(java_command, quote, "") & "): set JAVA_HOME or add java to the PATH"
		WScript.Quit 127
	End If
End If

Dim command
command = "cmd /c " & quote & "set " & quote & "FMPJ_HOME=" & fmpj_home & quote
If java_home <> "" Then command = command & "&& set " & quote & "JAVA_HOME=" & java_home & quote
command = command & "&& " & java_command
If jvm_opts <> "" Then command = command & " " & jvm_opts
command = command & " " & java_ld_path & " " & java_classpath & " " & java_class & quote

' What to check when WMI cannot be reached, for the errors whose cause is known: a line with the cause and a line with what to do.
' 462 (0x1CE) is what Windows says when the firewall of the machine blocks WMI (after about twenty seconds), and 70 (0x46, "Permission
' denied") is what it says when the machine filters the remote logon of its local administrators (UAC on and no LocalAccountTokenFilterPolicy).
Function ConnectHint(number, machine)
	Select Case number
		Case 462
			ConnectHint = "Cause: " & machine & " does not exist, is off, or its firewall blocks WMI." & vbCrLf & _
				"Action: on " & machine & ", as administrator, run: Enable-NetFirewallRule -DisplayGroup " & quote & "Windows Management Instrumentation (WMI)" & quote
		Case 70
			ConnectHint = "Cause: " & machine & " refuses the remote logon of its local administrator accounts (UAC)." & vbCrLf & _
				"Action: on " & machine & ", as administrator, run: reg add HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System /v LocalAccountTokenFilterPolicy /t REG_DWORD /d 1 /f"
		Case Else
			ConnectHint = ""
	End Select
End Function

' The same for the codes that Win32_Process.Create returns most often.
Function CreateHint(code, machine)
	Select Case code
		Case 2
			CreateHint = "Cause: the user has no access to create processes on " & machine & "." & vbCrLf & _
				"Action: use an account that is an administrator on " & machine & "."
		Case 3
			CreateHint = "Cause: the user has not enough privileges on " & machine & " to create the process." & vbCrLf & _
				"Action: use an account that is an administrator on " & machine & "."
		Case 9
			CreateHint = "Cause: the command or its directory does not exist on " & machine & "." & vbCrLf & _
				"Action: install FastMPJ and Java in the same directories on every machine (" & fmpj_home & ")."
		Case 21
			CreateHint = "Cause: " & machine & " did not accept the command line." & vbCrLf & _
				"Action: check the paths of FastMPJ and Java and the options of the daemon (fmpjDaemonJvmOpts)."
		Case Else
			CreateHint = ""
	End Select
End Function

Dim objWMIService, objProcess, objStartup, objConfig, errReturn, intProcessID, hint
On Error Resume Next
Set objWMIService = GetObject("winmgmts:" & "{impersonationLevel=impersonate}!\\" & machine & "\root\cimv2")
If Err.Number <> 0 Then
	WScript.Echo "Cannot connect to WMI on " & machine & ": " & Err.Description & " (0x" & Hex(Err.Number) & ")"
	hint = ConnectHint(Err.Number, machine)
	If hint <> "" Then WScript.Echo hint
	WScript.Quit 1
End If
On Error GoTo 0

Set objProcess = objWMIService.Get("Win32_Process")
Set objStartup = objWMIService.Get("Win32_ProcessStartup")
Set objConfig = objStartup.SpawnInstance_()
objConfig.ShowWindow = 0

errReturn = objProcess.Create(command, Null, objConfig, intProcessID)

If errReturn <> 0 Then
	WScript.Echo "Win32_Process.Create failed on " & machine & " with error " & errReturn
	hint = CreateHint(errReturn, machine)
	If hint <> "" Then WScript.Echo hint
	WScript.Echo "command = " & command
	WScript.Quit errReturn
End If
