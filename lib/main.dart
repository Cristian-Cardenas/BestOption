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

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refreshState();
    _loadConfig();
    _refreshOfferLogCount();
    _refreshAccessibilityState();
    _refreshManualTap();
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
  Widget build(BuildContext context) => Scaffold(
        appBar: AppBar(
          title: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Text('BestOption'),
              Text(
                _running ? 'Overlay activo' : 'Overlay detenido',
                style: Theme.of(context).textTheme.labelSmall?.copyWith(
                      color: _running ? OverlayApp._accent : OverlayApp._muted,
                      fontWeight: FontWeight.w500,
                    ),
              ),
            ],
          ),
        ),
        body: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(16, 12, 16, 28),
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 460),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  // ---- Estado del servicio ----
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
                  const SizedBox(height: 16),

                  // ---- Umbrales ----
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
                  const SizedBox(height: 16),

                  // ---- Accesibilidad (auto-click) ----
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
                  const SizedBox(height: 16),

                  // ---- Zona de click manual ----
                  _SectionCard(
                    icon: Icons.my_location,
                    title: 'Zona de click manual',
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
                  const SizedBox(height: 16),

                  // ---- Registros ----
                  _SectionCard(
                    icon: Icons.receipt_long,
                    title: 'Registros',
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
                ],
              ),
            ),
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
  const _StatusDot({required this.active});
  final bool active;

  @override
  Widget build(BuildContext context) {
    final color = active ? OverlayApp._accent : const Color(0xFFFF6B5E);
    return Container(
      width: 10,
      height: 10,
      decoration: BoxDecoration(
        color: color,
        shape: BoxShape.circle,
        boxShadow: [BoxShadow(color: color.withValues(alpha: 0.5), blurRadius: 6)],
      ),
    );
  }
}