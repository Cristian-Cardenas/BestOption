import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() => runApp(const OverlayApp());

class OverlayApp extends StatelessWidget {
  const OverlayApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
        title: 'BestOption',
        debugShowCheckedModeBanner: false,
        theme: _darkTheme(),
        home: const OverlayHomePage(),
      );

  // -------- Tema oscuro minimalista --------
  static const Color _bg = Color(0xFF0C0F14);
  static const Color _surface = Color(0xFF151A22);
  static const Color _border = Color(0xFF252C38);
  static const Color _text = Color(0xFFE6EBF3);
  static const Color _muted = Color(0xFF8B95A8);
  static const Color _accent = Color(0xFF5BE0B7);

  static ThemeData _darkTheme() {
    final base = ThemeData(brightness: Brightness.dark, useMaterial3: true);
    return base.copyWith(
      scaffoldBackgroundColor: _bg,
      colorScheme: const ColorScheme.dark(
        primary: _accent,
        onPrimary: Color(0xFF0A0E12),
        surface: _surface,
        onSurface: _text,
        onSurfaceVariant: _muted,
        error: Color(0xFFFF6B5E),
        onError: Color(0xFF1A0D0B),
      ),
      appBarTheme: const AppBarTheme(
        backgroundColor: _bg,
        elevation: 0,
        foregroundColor: _text,
        centerTitle: true,
        titleTextStyle: TextStyle(
          color: _text,
          fontSize: 19,
          fontWeight: FontWeight.w600,
          letterSpacing: 0.4,
        ),
      ),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: _surface,
        labelStyle: const TextStyle(color: _muted, fontSize: 14),
        enabledBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(12),
          borderSide: const BorderSide(color: _border),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(12),
          borderSide: const BorderSide(color: _accent, width: 1.4),
        ),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          backgroundColor: _accent,
          foregroundColor: const Color(0xFF0A0E12),
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
          padding: const EdgeInsets.symmetric(vertical: 14),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          foregroundColor: _text,
          side: const BorderSide(color: _border),
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
          padding: const EdgeInsets.symmetric(vertical: 14),
        ),
      ),
      snackBarTheme: const SnackBarThemeData(
        backgroundColor: _surface,
        contentTextStyle: TextStyle(color: _text),
        behavior: SnackBarBehavior.floating,
      ),
      dividerTheme: const DividerThemeData(color: _border, thickness: 1),
    );
  }
}

class OverlayHomePage extends StatefulWidget {
  const OverlayHomePage({super.key});
  @override
  State<OverlayHomePage> createState() => _OverlayHomePageState();
}

class _OverlayHomePageState extends State<OverlayHomePage> with WidgetsBindingObserver {
  static const _channel = MethodChannel('com.example.bo2/overlay');
  bool _permissionGranted = false;
  bool _running = false;

  final _minCtrl = TextEditingController(text: '1300');
  final _maxCtrl = TextEditingController(text: '1500');
  final _proxCtrl = TextEditingController(text: '2.0');
  bool _saved = false;
  int _offerLogCount = 0;
  bool _offerLogEnabled = true;
  bool _accessibilityEnabled = false;
  Map<String, dynamic>? _manualTap;
  bool _useManualTap = false;
  // Auto-rechazo
  bool _autoRejectEnabled = false;
  Map<String, dynamic>? _rejectManualTap;
  bool _useRejectManualTap = false;
  Map<String, dynamic>? _reject2ManualTap;
  bool _useReject2ManualTap = false;
  int _debugLogCount = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refreshState();
    _loadConfig();
    _refreshOfferLogCount();
    _refreshAccessibilityState();
    _refreshManualTap();
    _refreshAutoRejectState();
    _refreshRejectManualTap();
    _refreshDebugLogCount();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _minCtrl.dispose();
    _maxCtrl.dispose();
    _proxCtrl.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _refreshState();
      _refreshAccessibilityState();
      _refreshManualTap();
      _refreshAutoRejectState();
      _refreshRejectManualTap();
      _refreshDebugLogCount();
    }
  }

  Future<void> _refreshState() async {
    try {
      final granted = await _channel.invokeMethod<bool>('isOverlayPermissionGranted') ?? false;
      if (mounted) setState(() => _permissionGranted = granted);
    } on MissingPluginException {
      // Running on non-Android platforms (for example, widget tests).
    }
  }

  // Interpreta el texto como número, ignorando separadores de miles (1.100 | 1100).
  double _parseRate(String s) {
    final t = s.trim().replaceAll('.', '').replaceAll(',', '');
    return double.tryParse(t) ?? 0;
  }

  String _formatRate(double v) => v.toStringAsFixed(0);

  double _parseDec(String s) => double.tryParse(s.trim().replaceAll(',', '.')) ?? 0;
  String _formatDec(double v) => v.toStringAsFixed(1);

  Future<void> _loadConfig() async {
    try {
      final cfg = await _channel.invokeMethod<Map>('getConfig');
      if (cfg != null) {
        _minCtrl.text = _formatRate((cfg['rateMin'] as num).toDouble());
        _maxCtrl.text = _formatRate((cfg['rateMax'] as num).toDouble());
        _proxCtrl.text = _formatDec((cfg['prox'] as num).toDouble());
        if (mounted) setState(() => _saved = true);
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _saveConfig() async {
    final min = _parseRate(_minCtrl.text);
    final max = _parseRate(_maxCtrl.text);
    final pfar = _parseDec(_proxCtrl.text);
    await _channel.invokeMethod('saveConfig', {
      'rateMin': min,
      'rateMax': max,
      'prox': pfar,
    });
    if (mounted) {
      setState(() {
        _minCtrl.text = _formatRate(min);
        _maxCtrl.text = _formatRate(max);
        _proxCtrl.text = _formatDec(pfar);
        _saved = true;
      });
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Configuración guardada')));
    }
  }

  Future<void> _resetConfig() async {
    await _channel.invokeMethod('resetConfig');
    await _loadConfig();
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Valores restaurados')));
    }
  }

  Future<void> _refreshOfferLogCount() async {
    try {
      final n = await _channel.invokeMethod<int>('getOfferLogCount') ?? 0;
      final enabled = await _channel.invokeMethod<bool>('getOfferLogEnabled') ?? true;
      if (mounted) {
        setState(() {
          _offerLogCount = n;
          _offerLogEnabled = enabled;
        });
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _toggleOfferLog(bool v) async {
    setState(() => _offerLogEnabled = v);
    try {
      await _channel.invokeMethod('setOfferLogEnabled', {'enabled': v});
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _clearOfferLog() async {
    try {
      await _channel.invokeMethod('clearOfferLog');
      if (mounted) {
        setState(() => _offerLogCount = 0);
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('Registros borrados')),
        );
      }
    } on MissingPluginException {
      // widget test
    }
  }

  // --- Diagnóstico ---
  Future<void> _refreshDebugLogCount() async {
    try {
      final n = await _channel.invokeMethod<int>('getDebugLogCount') ?? 0;
      if (mounted) setState(() => _debugLogCount = n);
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _showDebugLog() async {
    String log = '';
    try {
      log = await _channel.invokeMethod<String>('getDebugLog') ?? '';
    } on MissingPluginException {
      // widget test
    }
    if (!mounted) return;
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('Log de diagnóstico ($_debugLogCount líneas)'),
        content: SizedBox(
          width: double.maxFinite,
          child: SingleChildScrollView(
            child: SelectableText(log.isEmpty ? 'Sin registros de diagnóstico.' : log,
                style: const TextStyle(fontSize: 11, fontFamily: 'monospace')),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () async {
              await Clipboard.setData(ClipboardData(text: log));
              if (ctx.mounted) {
                ScaffoldMessenger.of(ctx).showSnackBar(const SnackBar(content: Text('Copiado al portapapeles')));
              }
            },
            child: const Text('Copiar'),
          ),
          TextButton(
            onPressed: () async {
              await _channel.invokeMethod('clearDebugLog');
              if (mounted) setState(() => _debugLogCount = 0);
              if (ctx.mounted) Navigator.of(ctx).pop();
            },
            child: const Text('Borrar'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('Cerrar'),
          ),
        ],
      ),
    );
    await _refreshDebugLogCount();
  }

  Future<void> _refreshAccessibilityState() async {
    try {
      final enabled = await _channel.invokeMethod<bool>('isAccessibilityServiceEnabled') ?? false;
      if (mounted) setState(() => _accessibilityEnabled = enabled);
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _openAccessibilitySettings() async {
    try {
      await _channel.invokeMethod('openAccessibilitySettings');
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _refreshManualTap() async {
    try {
      final pt = await _channel.invokeMethod<Map?>('getManualTap');
      final use = await _channel.invokeMethod<bool>('isUseManualTap') ?? false;
      if (mounted) {
        setState(() {
          _manualTap = pt == null ? null : Map<String, dynamic>.from(pt);
          _useManualTap = use || (pt != null);
        });
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _startPickTapLocation() async {
    try {
      await _channel.invokeMethod('startPickTapLocation');
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(const SnackBar(
          content: Text('Toca en pantalla donde está el botón naranja. La zona se guardará automáticamente.'),
        ));
      }
    } on PlatformException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(e.message ?? 'Error')));
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _clearManualTap() async {
    try {
      await _channel.invokeMethod('clearManualTap');
      if (mounted) {
        setState(() {
          _manualTap = null;
          _useManualTap = false;
        });
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _toggleUseManualTap(bool v) async {
    try {
      await _channel.invokeMethod('setUseManualTap', {'value': v});
      if (mounted) setState(() => _useManualTap = v);
    } on MissingPluginException {
      // widget test
    }
  }

  // --- Auto-rechazo ---
  Future<void> _refreshAutoRejectState() async {
    try {
      final enabled = await _channel.invokeMethod<bool>('isAutoRejectEnabled') ?? false;
      if (mounted) setState(() => _autoRejectEnabled = enabled);
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _toggleAutoReject(bool v) async {
    try {
      await _channel.invokeMethod('setAutoRejectEnabled', {'value': v});
      if (mounted) setState(() => _autoRejectEnabled = v);
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _refreshRejectManualTap() async {
    try {
      final pt = await _channel.invokeMethod<Map?>('getRejectManualTap');
      final use = await _channel.invokeMethod<bool>('isUseRejectManualTap') ?? false;
      final pt2 = await _channel.invokeMethod<Map?>('getReject2ManualTap');
      final use2 = await _channel.invokeMethod<bool>('isUseReject2ManualTap') ?? false;
      if (mounted) {
        setState(() {
          _rejectManualTap = pt == null ? null : Map<String, dynamic>.from(pt);
          _useRejectManualTap = use || (pt != null);
          _reject2ManualTap = pt2 == null ? null : Map<String, dynamic>.from(pt2);
          _useReject2ManualTap = use2 || (pt2 != null);
        });
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _startPickRejectTapLocation({int slot = 1}) async {
    try {
      await _channel.invokeMethod('startPickRejectTapLocation', {'slot': slot});
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
          content: Text(slot == 2
              ? 'Toca el SEGUNDO punto de rechazo (confirmar "Rechazo permitido").'
              : 'Toca en pantalla donde está el botón RECHAZAR / No gracias.'),
        ));
      }
    } on PlatformException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(e.message ?? 'Error')));
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _clearRejectManualTap() async {
    try {
      await _channel.invokeMethod('clearRejectManualTap');
      if (mounted) {
        setState(() {
          _rejectManualTap = null;
          _useRejectManualTap = false;
        });
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _toggleUseRejectManualTap(bool v) async {
    try {
      await _channel.invokeMethod('setUseRejectManualTap', {'value': v});
      if (mounted) setState(() => _useRejectManualTap = v);
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _clearReject2ManualTap() async {
    try {
      await _channel.invokeMethod('clearReject2ManualTap');
      if (mounted) {
        setState(() {
          _reject2ManualTap = null;
          _useReject2ManualTap = false;
        });
      }
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _toggleUseReject2ManualTap(bool v) async {
    try {
      await _channel.invokeMethod('setUseReject2ManualTap', {'value': v});
      if (mounted) setState(() => _useReject2ManualTap = v);
    } on MissingPluginException {
      // widget test
    }
  }

  Future<void> _showOfferLog() async {
    String log = '';
    try {
      log = await _channel.invokeMethod<String>('getOfferLog') ?? '';
    } on MissingPluginException {
      // widget test
    }
    if (!mounted) return;
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('Ofertas registradas ($_offerLogCount)'),
        content: SizedBox(
          width: double.maxFinite,
          child: SingleChildScrollView(
            child: SelectableText(log.isEmpty ? 'Sin registros.' : log),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () async {
              await Clipboard.setData(ClipboardData(text: log));
              if (ctx.mounted) {
                ScaffoldMessenger.of(ctx).showSnackBar(const SnackBar(content: Text('Copiado al portapapeles')));
              }
            },
            child: const Text('Copiar'),
          ),
          TextButton(
            onPressed: () async {
              await _channel.invokeMethod('clearOfferLog');
              if (mounted) {
                setState(() => _offerLogCount = 0);
              }
              if (ctx.mounted) Navigator.of(ctx).pop();
            },
            child: const Text('Borrar'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('Cerrar'),
          ),
        ],
      ),
    );
    await _refreshOfferLogCount();
  }

  Future<void> _start() async {
    if (!_permissionGranted) {
      await _channel.invokeMethod('requestOverlayPermission');
      return;
    }
    await _channel.invokeMethod('startOverlay');
    if (mounted) setState(() => _running = true);
  }

  Future<void> _stop() async {
    await _channel.invokeMethod('stopOverlay');
    if (mounted) setState(() => _running = false);
  }

  @override
  Widget build(BuildContext context) => DefaultTabController(
        length: 5,
        child: Scaffold(
          appBar: AppBar(
            title: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.center,
              children: [
                const Text('BestOption'),
                const SizedBox(height: 2),
                Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    // Overlay status
                    _StatusDot(active: _running, size: 8),
                    const SizedBox(width: 6),
                    Text(
                      _running ? 'Overlay activo' : 'Overlay detenido',
                      style: Theme.of(context).textTheme.labelSmall?.copyWith(
                            color: _running ? OverlayApp._accent : Theme.of(context).colorScheme.error,
                            fontWeight: FontWeight.w500,
                          ),
                    ),
                    const SizedBox(width: 16),
                    // Accessibility status
                    _StatusDot(active: _accessibilityEnabled, size: 8),
                    const SizedBox(width: 6),
                    Text(
                      _accessibilityEnabled ? 'Accesibilidad ON' : 'Accesibilidad OFF',
                      style: Theme.of(context).textTheme.labelSmall?.copyWith(
                            color: _accessibilityEnabled ? OverlayApp._accent : Theme.of(context).colorScheme.error,
                            fontWeight: FontWeight.w500,
                          ),
                    ),
                  ],
                ),
              ],
            ),
            bottom: TabBar(
              isScrollable: true,
              tabAlignment: TabAlignment.start,
              labelPadding: const EdgeInsets.symmetric(horizontal: 12),
              tabs: const [
                Tab(icon: Icon(Icons.control_point, size: 18), text: 'Control'),
                Tab(icon: Icon(Icons.tune, size: 18), text: 'Tarifas'),
                Tab(icon: Icon(Icons.touch_app, size: 18), text: 'Auto-click'),
                Tab(icon: Icon(Icons.block, size: 18), text: 'Auto-rechazo'),
                Tab(icon: Icon(Icons.receipt_long, size: 18), text: 'Registros'),
              ],
            ),
          ),
          body: TabBarView(
            children: [
              // ---- PESTAÑA 1: CONTROL ----
              _TabBody(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _SectionCard(
                      icon: Icons.layers_outlined,
                      title: 'Servicio overlay',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Row(
                            children: [
                              _StatusDot(active: _permissionGranted),
                              const SizedBox(width: 10),
                              Expanded(
                                child: Text(
                                  _permissionGranted
                                      ? 'Permiso de superposición concedido'
                                      : 'Falta permiso de superposición',
                                  style: TextStyle(
                                    fontSize: 14,
                                    fontWeight: FontWeight.w500,
                                    color: _permissionGranted ? OverlayApp._accent : Theme.of(context).colorScheme.error,
                                  ),
                                ),
                              ),
                            ],
                          ),
                          const SizedBox(height: 14),
                          Row(
                            children: [
                              Expanded(
                                child: FilledButton.icon(
                                  onPressed: _start,
                                  icon: Icon(_permissionGranted ? Icons.play_arrow : Icons.lock_open),
                                  label: Text(_permissionGranted ? 'Iniciar' : 'Conceder permiso'),
                                ),
                              ),
                              const SizedBox(width: 10),
                              Expanded(
                                child: OutlinedButton.icon(
                                  onPressed: _running ? _stop : null,
                                  icon: const Icon(Icons.stop),
                                  label: const Text('Detener'),
                                ),
                              ),
                            ],
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),

              // ---- PESTAÑA 2: TARIFAS ----
              _TabBody(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _SectionCard(
                      icon: Icons.tune,
                      title: 'Umbrales de tarifa',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            'COP/km: menor que el mínimo = MALO · entre = REGULAR · mayor que el máximo = BUENO.',
                            style: Theme.of(context).textTheme.bodySmall?.copyWith(color: OverlayApp._muted, height: 1.4),
                          ),
                          const SizedBox(height: 14),
                          _field(_minCtrl, 'Mínimo normal (COP/km)', Icons.trending_down),
                          const SizedBox(height: 10),
                          _field(_maxCtrl, 'Máximo normal (COP/km)', Icons.trending_up),
                          const SizedBox(height: 14),
                          Text('Distancia (primer km)', style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600)),
                          const SizedBox(height: 4),
                          Text(
                            'Menor que el límite = Cerca · mayor que el límite = Lejos.',
                            style: Theme.of(context).textTheme.bodySmall?.copyWith(color: OverlayApp._muted, height: 1.4),
                          ),
                          const SizedBox(height: 10),
                          _field(_proxCtrl, 'Límite Cerca/Lejos (km)', Icons.straighten),
                          const SizedBox(height: 16),
                          Row(
                            children: [
                              Expanded(
                                child: OutlinedButton.icon(
                                  onPressed: _resetConfig,
                                  icon: const Icon(Icons.restore),
                                  label: const Text('Restaurar'),
                                ),
                              ),
                              const SizedBox(width: 10),
                              Expanded(
                                child: FilledButton.icon(
                                  onPressed: _saveConfig,
                                  icon: Icon(_saved ? Icons.check : Icons.save_outlined),
                                  label: Text(_saved ? 'Guardado' : 'Guardar'),
                                ),
                              ),
                            ],
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),

              // ---- PESTAÑA 3: AUTO-CLICK ----
              _TabBody(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _SectionCard(
                      icon: Icons.touch_app,
                      title: 'Auto-click "Seguir aceptando"',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Row(
                            children: [
                              _StatusDot(active: _accessibilityEnabled),
                              const SizedBox(width: 10),
                              Expanded(
                                child: Text(
                                  _accessibilityEnabled
                                      ? 'Accesibilidad activada'
                                      : 'Accesibilidad desactivada',
                                  style: TextStyle(
                                    fontSize: 14,
                                    fontWeight: FontWeight.w500,
                                    color: _accessibilityEnabled ? OverlayApp._accent : Theme.of(context).colorScheme.error,
                                  ),
                                ),
                              ),
                            ],
                          ),
                          const SizedBox(height: 12),
                          OutlinedButton.icon(
                            onPressed: _accessibilityEnabled ? null : _openAccessibilitySettings,
                            icon: const Icon(Icons.settings_accessibility),
                            label: Text(_accessibilityEnabled ? 'Activado' : 'Abrir ajustes'),
                          ),
                          if (!_accessibilityEnabled) ...[
                            const SizedBox(height: 8),
                            Text(
                              'Actívalo en Ajustes > Accesibilidad > Aplicaciones instaladas > BestOption. '
                              'Se desactiva tras cada reinstalación.',
                              style: Theme.of(context).textTheme.bodySmall?.copyWith(color: OverlayApp._muted, height: 1.4),
                            ),
                          ],
                        ],
                      ),
                    ),
                    const SizedBox(height: 12),
                    _SectionCard(
                      icon: Icons.my_location,
                      title: 'Zona de click manual (Aceptar)',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            'Si el auto-click no detecta el botón, elige tú mismo el punto de la pantalla donde tocar cuando aparezca el diálogo.',
                            style: Theme.of(context).textTheme.bodySmall?.copyWith(color: OverlayApp._muted, height: 1.4),
                          ),
                          const SizedBox(height: 12),
                          if (_manualTap != null) ...[
                            Row(
                              children: [
                                _StatusDot(active: _useManualTap),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: Text(
                                    'Punto guardado: X=${_manualTap!['x']}, Y=${_manualTap!['y']}',
                                    style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w500),
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 10),
                            Row(
                              children: [
                                Expanded(
                                  child: OutlinedButton.icon(
                                    onPressed: () => _toggleUseManualTap(!_useManualTap),
                                    icon: Icon(_useManualTap ? Icons.check_box : Icons.check_box_outline_blank),
                                    label: Text(_useManualTap ? 'Zona activa' : 'Usar zona'),
                                  ),
                                ),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: OutlinedButton.icon(
                                    onPressed: _clearManualTap,
                                    icon: const Icon(Icons.delete_outline),
                                    label: const Text('Borrar'),
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 10),
                          ],
                          FilledButton.icon(
                            onPressed: _startPickTapLocation,
                            icon: const Icon(Icons.ads_click),
                            label: Text(_manualTap == null ? 'Elegir punto de click' : 'Volver a elegir'),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),

              // ---- PESTAÑA 4: AUTO-RECHAZO ----
              _TabBody(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _SectionCard(
                      icon: Icons.block,
                      title: 'Auto-rechazar ofertas MALAS',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            'Rechaza automáticamente ofertas con COP/km menor al mínimo configurado (usa el valor de "Mínimo normal" en la pestaña Tarifas). '
                            'Se dispara en el primer frame válido sin esperar estabilidad.',
                            style: Theme.of(context).textTheme.bodySmall?.copyWith(color: OverlayApp._muted, height: 1.4),
                          ),
                          const SizedBox(height: 12),
                          SwitchListTile(
                            contentPadding: EdgeInsets.zero,
                            title: const Text('Activar auto-rechazo', style: TextStyle(fontSize: 14)),
                            subtitle: Text(
                              _autoRejectEnabled
                                  ? 'Activo: rechazará ofertas con tarifa MALA'
                                  : 'Inactivo: solo avisará (veredicto MALO en overlay)',
                              style: const TextStyle(color: OverlayApp._muted, fontSize: 12),
                            ),
                            value: _autoRejectEnabled,
                            onChanged: _toggleAutoReject,
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(height: 12),
                    _SectionCard(
                      icon: Icons.cancel_outlined,
                      title: 'Zona de click manual (Rechazar)',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            'Elige el punto de la pantalla donde está el botón "Rechazar" / "No gracias" para que el auto-rechazo pueda tocarlo.',
                            style: Theme.of(context).textTheme.bodySmall?.copyWith(color: OverlayApp._muted, height: 1.4),
                          ),
                          const SizedBox(height: 12),
                          if (_rejectManualTap != null) ...[
                            Row(
                              children: [
                                _StatusDot(active: _useRejectManualTap),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: Text(
                                    'Punto guardado: X=${_rejectManualTap!['x']}, Y=${_rejectManualTap!['y']}',
                                    style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w500),
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 10),
                            Row(
                              children: [
                                Expanded(
                                  child: OutlinedButton.icon(
                                    onPressed: () => _toggleUseRejectManualTap(!_useRejectManualTap),
                                    icon: Icon(_useRejectManualTap ? Icons.check_box : Icons.check_box_outline_blank),
                                    label: Text(_useRejectManualTap ? 'Zona activa' : 'Usar zona'),
                                  ),
                                ),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: OutlinedButton.icon(
                                    onPressed: _clearRejectManualTap,
                                    icon: const Icon(Icons.delete_outline),
                                    label: const Text('Borrar'),
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 10),
                          ],
                          FilledButton.icon(
                            onPressed: _startPickRejectTapLocation,
                            icon: const Icon(Icons.block),
                            label: Text(_rejectManualTap == null ? 'Elegir punto de RECHAZO' : 'Volver a elegir'),
                            style: FilledButton.styleFrom(
                              backgroundColor: Theme.of(context).colorScheme.error,
                              foregroundColor: Colors.white,
                            ),
                          ),
                          const SizedBox(height: 16),
                          const Divider(height: 1),
                          const SizedBox(height: 16),
                          Text(
                            'Segundo tap (opcional)',
                            style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600),
                          ),
                          const SizedBox(height: 6),
                          Text(
                            'Si el rechazo requiere 2 toques (p. ej. la X y luego "Rechazo permitido"), '
                            'configura el segundo punto. Se dispara inmediatamente después del primero, sin espera.',
                            style: Theme.of(context).textTheme.bodySmall?.copyWith(color: OverlayApp._muted, height: 1.4),
                          ),
                          const SizedBox(height: 12),
                          if (_reject2ManualTap != null) ...[
                            Row(
                              children: [
                                _StatusDot(active: _useReject2ManualTap),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: Text(
                                    '2º punto: X=${_reject2ManualTap!['x']}, Y=${_reject2ManualTap!['y']}',
                                    style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w500),
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 10),
                            Row(
                              children: [
                                Expanded(
                                  child: OutlinedButton.icon(
                                    onPressed: () => _toggleUseReject2ManualTap(!_useReject2ManualTap),
                                    icon: Icon(_useReject2ManualTap ? Icons.check_box : Icons.check_box_outline_blank),
                                    label: Text(_useReject2ManualTap ? 'Zona activa' : 'Usar zona'),
                                  ),
                                ),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: OutlinedButton.icon(
                                    onPressed: _clearReject2ManualTap,
                                    icon: const Icon(Icons.delete_outline),
                                    label: const Text('Borrar'),
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 10),
                          ],
                          OutlinedButton.icon(
                            onPressed: () => _startPickRejectTapLocation(slot: 2),
                            icon: const Icon(Icons.looks_two_outlined),
                            label: Text(_reject2ManualTap == null ? 'Elegir 2º punto' : 'Volver a elegir 2º punto'),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),

              // ---- PESTAÑA 5: REGISTROS ----
              _TabBody(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _SectionCard(
                      icon: Icons.receipt_long,
                      title: 'Registros de ofertas',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          SwitchListTile(
                            contentPadding: EdgeInsets.zero,
                            title: const Text('Guardar registros', style: TextStyle(fontSize: 14)),
                            subtitle: Text(
                              _offerLogEnabled
                                  ? 'Se guardan las ofertas detectadas'
                                  : 'No se guardarán nuevas ofertas',
                              style: const TextStyle(color: OverlayApp._muted, fontSize: 12),
                            ),
                            value: _offerLogEnabled,
                            onChanged: _toggleOfferLog,
                          ),
                          const SizedBox(height: 8),
                          OutlinedButton.icon(
                            onPressed: _showOfferLog,
                            icon: const Icon(Icons.list_alt),
                            label: Text('Ofertas registradas ($_offerLogCount)'),
                          ),
                          const SizedBox(height: 8),
                          OutlinedButton.icon(
                            onPressed: _offerLogCount > 0 ? _clearOfferLog : null,
                            icon: const Icon(Icons.delete_outline),
                            label: const Text('Borrar registros guardados'),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(height: 12),
                    _SectionCard(
                      icon: Icons.bug_report_outlined,
                      title: 'Diagnóstico',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            'Log técnico persistente. Si la app se cuelga, deja de calcular o muestra '
                            '"no responde", ábrelo para revisar qué pasó (incluye crashes y avisos de ANR).',
                            style: Theme.of(context).textTheme.bodySmall?.copyWith(color: OverlayApp._muted, height: 1.4),
                          ),
                          const SizedBox(height: 12),
                          OutlinedButton.icon(
                            onPressed: _showDebugLog,
                            icon: const Icon(Icons.article_outlined),
                            label: Text('Ver log de diagnóstico ($_debugLogCount)'),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      );

  Widget _field(TextEditingController c, String label, [IconData? icon]) => TextField(
        controller: c,
        keyboardType: TextInputType.number,
        decoration: InputDecoration(
          labelText: label,
          prefixIcon: icon == null ? null : Icon(icon, size: 18, color: OverlayApp._muted),
        ),
      );
}

// ---- Widget contenedor de pestaña con scroll ----
class _TabBody extends StatelessWidget {
  const _TabBody({required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 460),
          child: child,
        ),
      ),
    );
  }
}

// ---- Widgets auxiliares ----
class _SectionCard extends StatelessWidget {
  const _SectionCard({required this.icon, required this.title, required this.child});
  final IconData icon;
  final String title;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return Material(
      color: OverlayApp._surface,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: const BorderSide(color: OverlayApp._border),
      ),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Icon(icon, size: 18, color: OverlayApp._accent),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    title,
                    style: Theme.of(context).textTheme.titleMedium?.copyWith(
                          fontWeight: FontWeight.w600,
                          color: OverlayApp._text,
                        ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 12),
            child,
          ],
        ),
      ),
    );
  }
}

class _StatusDot extends StatelessWidget {
  const _StatusDot({required this.active, this.size = 10});
  final bool active;
  final double size;

  @override
  Widget build(BuildContext context) {
    final color = active ? OverlayApp._accent : const Color(0xFFFF6B5E);
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: color,
        shape: BoxShape.circle,
        boxShadow: [BoxShadow(color: color.withValues(alpha: 0.5), blurRadius: 6)],
      ),
    );
  }
}