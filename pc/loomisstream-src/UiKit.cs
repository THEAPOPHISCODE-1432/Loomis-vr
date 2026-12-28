using System;
using System.Collections.Generic;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shapes;

namespace LoomisStream
{
    // Every colour in the window comes from a role. Brushes made with Ui.Brush(role) are remembered
    // weakly, so switching between the light and dark palettes recolours the whole window in one go.
    public enum UiRole
    {
        Bg, Sheet, Inset, Track, Thumb, ThumbBorder, Hairline, HairlineSoft,
        Text, TextSecondary, TextTertiary, TextDisabled,
        Accent, AccentHover, AccentPressed, Green, Orange, Red,
        StatusBg, Icon, WindowIcon, Diagram, DiagramFill, NumberBg, NumberText,
        FooterBg, WindowBorder, InputBg, InputBorder, Hover, Danger, OnAccent
    }

    public interface IThemed
    {
        void OnThemeChanged(bool animate);
    }

    public static class Ui
    {
        public static readonly FontFamily DisplayFont = new FontFamily("Segoe UI Variable Display, Segoe UI");
        public static readonly FontFamily TextFont = new FontFamily("Segoe UI Variable Text, Segoe UI");
        public static readonly FontFamily MonoFont = new FontFamily("Cascadia Mono, Consolas, Courier New");

        private const int RoleCount = (int)UiRole.OnAccent + 1;
        private static readonly Color[] LightColors = new Color[RoleCount];
        private static readonly Color[] DarkColors = new Color[RoleCount];

        private sealed class TrackedBrush { public WeakReference Ref; public UiRole Role; public byte Alpha; }
        private static readonly List<TrackedBrush> Tracked = new List<TrackedBrush>();
        private static readonly List<WeakReference> Themed = new List<WeakReference>();
        private static Color[] _current = LightColors;
        private static bool _dark;
        private static bool _initialized;

        static Ui()
        {
            // Light palette: near-white surfaces, soft grey insets, black text and one bright blue accent.
            Set(LightColors, UiRole.Bg, 0xF7F7FA);
            Set(LightColors, UiRole.Sheet, 0xFFFFFF);
            Set(LightColors, UiRole.Inset, 0xF2F2F6);
            Set(LightColors, UiRole.Track, 0xECECF1);
            Set(LightColors, UiRole.Thumb, 0xFFFFFF);
            Set(LightColors, UiRole.ThumbBorder, 0xD9D9DF);
            Set(LightColors, UiRole.Hairline, 0xE3E3E8);
            Set(LightColors, UiRole.HairlineSoft, 0xE9E9EE);
            Set(LightColors, UiRole.Text, 0x1C1C1E);
            Set(LightColors, UiRole.TextSecondary, 0x6E6E73);
            Set(LightColors, UiRole.TextTertiary, 0x8E8E93);
            Set(LightColors, UiRole.TextDisabled, 0xA9A9AF);
            Set(LightColors, UiRole.Accent, 0x0A84FF);
            Set(LightColors, UiRole.AccentHover, 0x0077ED);
            Set(LightColors, UiRole.AccentPressed, 0x0068D6);
            Set(LightColors, UiRole.Green, 0x2DBE6C);
            Set(LightColors, UiRole.Orange, 0xE0940B);
            Set(LightColors, UiRole.Red, 0xD93A30);
            Set(LightColors, UiRole.StatusBg, 0xECECF1);
            Set(LightColors, UiRole.Icon, 0x8A8A8F);
            Set(LightColors, UiRole.WindowIcon, 0x17171A);
            Set(LightColors, UiRole.Diagram, 0x88888E);
            Set(LightColors, UiRole.DiagramFill, 0xEAEAEE);
            Set(LightColors, UiRole.NumberBg, 0xE5E5EA);
            Set(LightColors, UiRole.NumberText, 0x3A3A3C);
            Set(LightColors, UiRole.FooterBg, 0xF0F0F4);
            Set(LightColors, UiRole.WindowBorder, 0xD5D5DB);
            Set(LightColors, UiRole.InputBg, 0xFFFFFF);
            Set(LightColors, UiRole.InputBorder, 0xD8D8DE);
            Set(LightColors, UiRole.Hover, 0xECECF0);
            Set(LightColors, UiRole.Danger, 0xE5484D);
            Set(LightColors, UiRole.OnAccent, 0xFFFFFF);

            // Dark palette: quiet charcoal surfaces, soft grey controls and the same blue accent.
            Set(DarkColors, UiRole.Bg, 0x141416);
            Set(DarkColors, UiRole.Sheet, 0x1C1C1E);
            Set(DarkColors, UiRole.Inset, 0x1F1F22);
            Set(DarkColors, UiRole.Track, 0x2C2C2E);
            Set(DarkColors, UiRole.Thumb, 0x636366);
            Set(DarkColors, UiRole.ThumbBorder, 0x77777B);
            Set(DarkColors, UiRole.Hairline, 0x333338);
            Set(DarkColors, UiRole.HairlineSoft, 0x2E2E32);
            Set(DarkColors, UiRole.Text, 0xF2F2F7);
            Set(DarkColors, UiRole.TextSecondary, 0xAEAEB2);
            Set(DarkColors, UiRole.TextTertiary, 0x8E8E93);
            Set(DarkColors, UiRole.TextDisabled, 0x636366);
            Set(DarkColors, UiRole.Accent, 0x0A84FF);
            Set(DarkColors, UiRole.AccentHover, 0x2A96FF);
            Set(DarkColors, UiRole.AccentPressed, 0x0071E3);
            Set(DarkColors, UiRole.Green, 0x30D158);
            Set(DarkColors, UiRole.Orange, 0xFF9F0A);
            Set(DarkColors, UiRole.Red, 0xFF453A);
            Set(DarkColors, UiRole.StatusBg, 0x28282B);
            Set(DarkColors, UiRole.Icon, 0x98989D);
            Set(DarkColors, UiRole.WindowIcon, 0xF5F5F7);
            Set(DarkColors, UiRole.Diagram, 0x97979C);
            Set(DarkColors, UiRole.DiagramFill, 0x232326);
            Set(DarkColors, UiRole.NumberBg, 0x3A3A3C);
            Set(DarkColors, UiRole.NumberText, 0xE5E5EA);
            Set(DarkColors, UiRole.FooterBg, 0x101012);
            Set(DarkColors, UiRole.WindowBorder, 0x2E2E32);
            Set(DarkColors, UiRole.InputBg, 0x2C2C2E);
            Set(DarkColors, UiRole.InputBorder, 0x3A3A3C);
            Set(DarkColors, UiRole.Hover, 0x2A2A2D);
            Set(DarkColors, UiRole.Danger, 0xE5484D);
            Set(DarkColors, UiRole.OnAccent, 0xFFFFFF);
        }

        private static void Set(Color[] palette, UiRole role, uint rgb)
        {
            palette[(int)role] = System.Windows.Media.Color.FromRgb((byte)(rgb >> 16), (byte)(rgb >> 8), (byte)rgb);
        }

        public static bool IsDark { get { return _dark; } }
        public static Color Color(UiRole role)
        {
            EnsureInit();
            return _current[(int)role];
        }

        private static void EnsureInit()
        {
            if (_initialized) return;
            _initialized = true;
            _current = _dark ? DarkColors : LightColors;
        }

        public static SolidColorBrush Brush(UiRole role, byte alpha = 255)
        {
            EnsureInit();
            var b = new SolidColorBrush(System.Windows.Media.Color.FromArgb(alpha, _current[(int)role].R, _current[(int)role].G, _current[(int)role].B));
            Tracked.Add(new TrackedBrush { Ref = new WeakReference(b), Role = role, Alpha = alpha });
            return b;
        }

        public static void RegisterThemed(IThemed control)
        {
            Themed.Add(new WeakReference(control));
        }

        // Switches the palette. Every tracked brush keeps the new colour as its base value and briefly
        // animates from the old one, which gives a smooth cross-fade in both directions.
        public static void SetDark(bool dark, bool animate)
        {
            EnsureInit();
            if (_dark == dark && _initialized) return;
            _dark = dark;
            _initialized = true;
            _current = dark ? DarkColors : LightColors;
            var ease = EaseInOut();
            for (int i = Tracked.Count - 1; i >= 0; i--)
            {
                var tb = Tracked[i];
                var b = tb.Ref.Target as SolidColorBrush;
                if (b == null) { Tracked.RemoveAt(i); continue; }
                Color from = b.Color;
                Color to = System.Windows.Media.Color.FromArgb(tb.Alpha, _current[(int)tb.Role].R, _current[(int)tb.Role].G, _current[(int)tb.Role].B);
                b.BeginAnimation(SolidColorBrush.ColorProperty, null);
                b.Color = to;
                if (animate && from != to)
                {
                    var a = new ColorAnimation(from, to, TimeSpan.FromMilliseconds(200)) { EasingFunction = ease };
                    b.BeginAnimation(SolidColorBrush.ColorProperty, a);
                }
            }
            for (int i = Themed.Count - 1; i >= 0; i--)
            {
                var t = Themed[i].Target as IThemed;
                if (t == null) { Themed.RemoveAt(i); continue; }
                try { t.OnThemeChanged(animate); } catch { }
            }
        }

        public static SolidColorBrush Local(Color c) { return new SolidColorBrush(c); }
        public static SolidColorBrush Local(uint rgb) { return new SolidColorBrush(System.Windows.Media.Color.FromRgb((byte)(rgb >> 16), (byte)(rgb >> 8), (byte)rgb)); }

        public static TextBlock Text(string text, double size, UiRole role, FontWeight? weight = null, FontFamily family = null, byte alpha = 255)
        {
            var tb = new TextBlock
            {
                Text = text,
                FontSize = size,
                Foreground = Brush(role, alpha),
                FontWeight = weight ?? FontWeights.Normal,
                FontFamily = family ?? TextFont,
                TextWrapping = TextWrapping.Wrap,
                VerticalAlignment = VerticalAlignment.Center
            };
            TextOptions.SetTextRenderingMode(tb, TextRenderingMode.ClearType);
            TextOptions.SetTextFormattingMode(tb, TextFormattingMode.Ideal);
            return tb;
        }

        // Old colour-based icon (for things that change colour themselves, like the window buttons).
        public static Viewbox Icon(string data, double size, Color color, double stroke = 2.0, bool filled = false)
        {
            Path path;
            return MakeIcon(data, size, color, stroke, filled, out path);
        }

        public static Viewbox MakeIcon(string data, double size, Color color, double stroke, bool filled, out Path path)
        {
            path = new Path
            {
                Data = Geometry.Parse(data),
                Stroke = filled ? null : new SolidColorBrush(color),
                StrokeThickness = stroke,
                StrokeStartLineCap = PenLineCap.Round,
                StrokeEndLineCap = PenLineCap.Round,
                StrokeLineJoin = PenLineJoin.Round,
                Fill = filled ? new SolidColorBrush(color) : (Brush)Brushes.Transparent,
                SnapsToDevicePixels = false
            };
            var canvas = new Canvas { Width = 24, Height = 24 };
            canvas.Children.Add(path);
            return new Viewbox { Width = size, Height = size, Child = canvas, Stretch = Stretch.Uniform };
        }

        // Theme-aware icon: its brush follows the light/dark palette automatically.
        public static Viewbox Icon(string data, double size, UiRole role, double stroke = 2.0, bool filled = false)
        {
            Path path;
            return MakeIcon(data, size, role, stroke, filled, out path);
        }

        public static Viewbox MakeIcon(string data, double size, UiRole role, double stroke, bool filled, out Path path)
        {
            path = new Path
            {
                Data = Geometry.Parse(data),
                Stroke = filled ? null : Brush(role),
                StrokeThickness = stroke,
                StrokeStartLineCap = PenLineCap.Round,
                StrokeEndLineCap = PenLineCap.Round,
                StrokeLineJoin = PenLineJoin.Round,
                Fill = filled ? Brush(role) : (Brush)Brushes.Transparent,
                SnapsToDevicePixels = false
            };
            var canvas = new Canvas { Width = 24, Height = 24 };
            canvas.Children.Add(path);
            return new Viewbox { Width = size, Height = size, Child = canvas, Stretch = Stretch.Uniform };
        }

        public static CubicEase EaseOut() { return new CubicEase { EasingMode = EasingMode.EaseOut }; }
        public static QuadraticEase EaseInOut() { return new QuadraticEase { EasingMode = EasingMode.EaseInOut }; }

        public static DoubleAnimation Anim(double to, int ms, int delay = 0, IEasingFunction ease = null, double? from = null)
        {
            var a = new DoubleAnimation(to, TimeSpan.FromMilliseconds(ms));
            if (from.HasValue) a.From = from.Value;
            if (delay > 0) a.BeginTime = TimeSpan.FromMilliseconds(delay);
            a.EasingFunction = ease;
            return a;
        }

        public static ColorAnimation ColorAnim(Color to, int ms, int delay = 0, IEasingFunction ease = null)
        {
            var a = new ColorAnimation(to, TimeSpan.FromMilliseconds(ms));
            if (delay > 0) a.BeginTime = TimeSpan.FromMilliseconds(delay);
            a.EasingFunction = ease;
            return a;
        }

        public static StreamGeometry RoundedRect(Rect r, double radius)
        {
            double rad = Math.Max(0, Math.Min(radius, Math.Min(r.Width, r.Height) / 2.0));
            var g = new StreamGeometry();
            using (var ctx = g.Open())
            {
                Point p0 = new Point(r.Left + rad, r.Top);
                ctx.BeginFigure(p0, true, true);
                ctx.LineTo(new Point(r.Right - rad, r.Top), true, false);
                ctx.ArcTo(new Point(r.Right, r.Top + rad), new Size(rad, rad), 0, false, SweepDirection.Clockwise, true, false);
                ctx.LineTo(new Point(r.Right, r.Bottom - rad), true, false);
                ctx.ArcTo(new Point(r.Right - rad, r.Bottom), new Size(rad, rad), 0, false, SweepDirection.Clockwise, true, false);
                ctx.LineTo(new Point(r.Left + rad, r.Bottom), true, false);
                ctx.ArcTo(new Point(r.Left, r.Bottom - rad), new Size(rad, rad), 0, false, SweepDirection.Clockwise, true, false);
                ctx.LineTo(new Point(r.Left, r.Top + rad), true, false);
                ctx.ArcTo(p0, new Size(rad, rad), 0, false, SweepDirection.Clockwise, true, false);
            }
            g.Freeze();
            return g;
        }
    }

    // Small solid status dot (mockup style). It only breathes gently while something is in progress.
    public class StatusDot : Grid, IThemed
    {
        private readonly Ellipse _core;
        private readonly SolidColorBrush _fill = new SolidColorBrush(Ui.Color(UiRole.Green));
        private UiRole? _role;
        private bool _pulsing;
        private double _period = 1.6;

        public StatusDot()
        {
            Width = 10; Height = 10;
            HorizontalAlignment = HorizontalAlignment.Center;
            VerticalAlignment = VerticalAlignment.Center;
            _core = new Ellipse { Width = 9, Height = 9, Fill = _fill, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            Children.Add(_core);
            Unloaded += (s, e) => StopPulse();
            Ui.RegisterThemed(this);
        }

        // Role-based colour: re-read from the palette when the Windows theme changes.
        public void SetRole(UiRole role, bool pulsing, double periodSeconds = 1.6)
        {
            _role = role;
            Apply(Ui.Color(role), pulsing, periodSeconds);
        }

        public void Set(Color color, bool pulsing, double periodSeconds = 1.6)
        {
            _role = null;
            Apply(color, pulsing, periodSeconds);
        }

        public void OnThemeChanged(bool animate)
        {
            if (_role.HasValue) Apply(Ui.Color(_role.Value), _pulsing, _period);
        }

        private void Apply(Color color, bool pulsing, double periodSeconds)
        {
            _pulsing = pulsing;
            _period = periodSeconds;
            _fill.BeginAnimation(SolidColorBrush.ColorProperty, null);
            _fill.Color = color;
            StopPulse();
            if (!pulsing) return;
            double sec = Math.Max(0.8, periodSeconds);
            var ease = new SineEase { EasingMode = EasingMode.EaseInOut };
            _core.BeginAnimation(OpacityProperty, new DoubleAnimation(1.0, 0.45, TimeSpan.FromSeconds(sec)) { AutoReverse = true, RepeatBehavior = RepeatBehavior.Forever, EasingFunction = ease });
        }

        private void StopPulse()
        {
            _core.BeginAnimation(OpacityProperty, null);
            _core.Opacity = 1;
        }
    }

    // Main segmented switch: soft track with a sliding raised thumb.
    public class SegmentedControl : Grid
    {
        private readonly string[] _options;
        private readonly Border _track;
        private readonly Border _thumb;
        private readonly TranslateTransform _thumbTx = new TranslateTransform();
        private readonly TextBlock[] _labels;
        private readonly SolidColorBrush[] _labelBrushes;
        private int _selected;
        private bool _enabled = true;
        private double _thumbW;
        private bool _laidOut;

        public event Action<int> SelectionChanged;

        public SegmentedControl(string[] options, int selected, double height = 32)
        {
            _options = options;
            _selected = Math.Max(0, Math.Min(options.Length - 1, selected));
            Background = Brushes.Transparent;
            Cursor = Cursors.Hand;
            Height = height;
            ClipToBounds = false;

            _track = new Border { CornerRadius = new CornerRadius(7), Background = Ui.Brush(UiRole.Track) };
            Children.Add(_track);

            _thumb = new Border
            {
                CornerRadius = new CornerRadius(6),
                Margin = new Thickness(2),
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Stretch,
                Background = Ui.Brush(UiRole.Thumb),
                BorderBrush = Ui.Brush(UiRole.ThumbBorder),
                BorderThickness = new Thickness(1),
                RenderTransform = _thumbTx,
                IsHitTestVisible = false
            };
            Children.Add(_thumb);

            var grid = new Grid();
            _labels = new TextBlock[_options.Length];
            _labelBrushes = new SolidColorBrush[_options.Length];
            for (int i = 0; i < _options.Length; i++)
            {
                grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                var tb = new TextBlock
                {
                    Text = _options[i],
                    FontSize = 13.5,
                    FontWeight = FontWeights.SemiBold,
                    FontFamily = Ui.TextFont,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Center,
                    IsHitTestVisible = false
                };
                var b = Ui.Brush(i == _selected ? UiRole.Text : UiRole.TextSecondary);
                tb.Foreground = b;
                _labels[i] = tb; _labelBrushes[i] = b;
                Grid.SetColumn(tb, i);
                grid.Children.Add(tb);
            }
            Children.Add(grid);

            SizeChanged += (s, e) =>
            {
                _thumbW = Math.Max(0, (ActualWidth - 4) / _options.Length);
                _thumb.Width = _thumbW;
                UpdateThumb(false);
                _laidOut = true;
            };
            MouseLeftButtonDown += OnClick;
        }

        public int SelectedIndex { get { return _selected; } }

        public void SetSelected(int index, bool animate)
        {
            index = Math.Max(0, Math.Min(_options.Length - 1, index));
            _selected = index;
            var ease = Ui.EaseOut();
            for (int i = 0; i < _labels.Length; i++)
            {
                Color from = _labelBrushes[i].Color;
                Color to = Ui.Color(i == index ? UiRole.Text : UiRole.TextSecondary);
                _labelBrushes[i].BeginAnimation(SolidColorBrush.ColorProperty, null);
                _labelBrushes[i].Color = to;
                if (animate && from != to)
                    _labelBrushes[i].BeginAnimation(SolidColorBrush.ColorProperty, new ColorAnimation(from, to, TimeSpan.FromMilliseconds(140)) { EasingFunction = ease });
            }
            UpdateThumb(animate);
        }

        private void UpdateThumb(bool animate)
        {
            if (_thumbW <= 0 && ActualWidth > 0) _thumbW = Math.Max(0, (ActualWidth - 4) / _options.Length);
            double target = 2 + _selected * _thumbW;
            if (animate && _laidOut)
            {
                var a = new DoubleAnimation(target, TimeSpan.FromMilliseconds(180)) { EasingFunction = Ui.EaseOut() };
                _thumbTx.BeginAnimation(TranslateTransform.XProperty, a);
            }
            else
            {
                _thumbTx.BeginAnimation(TranslateTransform.XProperty, null);
                _thumbTx.X = target;
            }
        }

        public void SetEnabled(bool enabled)
        {
            if (_enabled == enabled) return;
            _enabled = enabled;
            BeginAnimation(OpacityProperty, new DoubleAnimation(enabled ? 1.0 : 0.5, TimeSpan.FromMilliseconds(160)));
            Cursor = enabled ? Cursors.Hand : Cursors.Arrow;
        }

        private void OnClick(object sender, MouseButtonEventArgs e)
        {
            if (!_enabled) return;
            double x = e.GetPosition(this).X;
            int idx = (int)(x / Math.Max(1, ActualWidth) * _options.Length);
            idx = Math.Max(0, Math.Min(_options.Length - 1, idx));
            if (idx == _selected) return;
            SetSelected(idx, true);
            var h = SelectionChanged;
            if (h != null) h(idx);
        }
    }

    // Compact settings selector: a quiet bar with a white/grey thumb and thin separators between choices.
    public class OptionBar : Grid
    {
        private readonly Border _thumb;
        private readonly TranslateTransform _tx = new TranslateTransform();
        private readonly TextBlock[] _labels;
        private readonly SolidColorBrush[] _brushes;
        private readonly double[] _xs;
        private readonly double[] _widths;
        private readonly double _height;
        private int _selected;
        private bool _enabled = true;
        private bool _laidOut;

        public event Action<int> SelectionChanged;

        public OptionBar(string[] options, int selected, double height, double fontSize, double[] widths)
        {
            _selected = Math.Max(0, Math.Min(options.Length - 1, selected));
            _height = height;
            _xs = new double[options.Length];
            _widths = widths;
            Background = Brushes.Transparent;
            Cursor = Cursors.Hand;
            Height = height;
            HorizontalAlignment = HorizontalAlignment.Right;
            ClipToBounds = false;

            Children.Add(new Border { CornerRadius = new CornerRadius(7), Background = Ui.Brush(UiRole.Track) });

            var separators = new Canvas { IsHitTestVisible = false };
            double x = 0;
            for (int i = 0; i < options.Length; i++)
            {
                _xs[i] = x;
                x += widths[i];
                if (i > 0)
                {
                    var line = new Border { Width = 1, Height = Math.Max(6, height - 14), Background = Ui.Brush(UiRole.Hairline), SnapsToDevicePixels = true };
                    Canvas.SetLeft(line, _xs[i] - 0.5);
                    Canvas.SetTop(line, 7);
                    separators.Children.Add(line);
                }
            }
            Children.Add(separators);

            _thumb = new Border
            {
                CornerRadius = new CornerRadius(6),
                Width = Math.Max(0, widths[_selected] - 4),
                Height = Math.Max(0, height - 4),
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(2),
                Background = Ui.Brush(UiRole.Thumb),
                BorderBrush = Ui.Brush(UiRole.ThumbBorder),
                BorderThickness = new Thickness(1),
                RenderTransform = _tx,
                IsHitTestVisible = false
            };
            Children.Add(_thumb);

            var grid = new Grid();
            _labels = new TextBlock[options.Length];
            _brushes = new SolidColorBrush[options.Length];
            for (int i = 0; i < options.Length; i++)
            {
                grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(widths[i]) });
                var tb = new TextBlock
                {
                    Text = options[i],
                    FontSize = fontSize,
                    FontWeight = FontWeights.Medium,
                    FontFamily = Ui.TextFont,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Center,
                    IsHitTestVisible = false
                };
                var b = Ui.Brush(i == _selected ? UiRole.Text : UiRole.TextSecondary);
                tb.Foreground = b;
                _labels[i] = tb; _brushes[i] = b;
                Grid.SetColumn(tb, i);
                grid.Children.Add(tb);
            }
            Children.Add(grid);

            UpdateThumb(false);
            SizeChanged += (s, e) => { _laidOut = true; UpdateThumb(false); };
            MouseLeftButtonDown += OnClick;
        }

        public int SelectedIndex { get { return _selected; } }

        public void SetSelected(int index, bool animate)
        {
            index = Math.Max(0, Math.Min(_labels.Length - 1, index));
            _selected = index;
            var ease = Ui.EaseOut();
            for (int i = 0; i < _brushes.Length; i++)
            {
                Color from = _brushes[i].Color;
                Color to = Ui.Color(i == index ? UiRole.Text : UiRole.TextSecondary);
                _brushes[i].BeginAnimation(SolidColorBrush.ColorProperty, null);
                _brushes[i].Color = to;
                if (animate && from != to)
                    _brushes[i].BeginAnimation(SolidColorBrush.ColorProperty, new ColorAnimation(from, to, TimeSpan.FromMilliseconds(140)) { EasingFunction = ease });
            }
            UpdateThumb(animate);
        }

        private void UpdateThumb(bool animate)
        {
            double target = _xs[_selected] + 2;
            double targetW = Math.Max(0, _widths[_selected] - 4);
            if (animate && _laidOut)
            {
                // Options can have different widths ("Balanced" is wider than "Low"), so the thumb
                // width follows the choice and animates along with the slide.
                double fromW = _thumb.ActualWidth > 0 ? _thumb.ActualWidth : targetW;
                var ease = Ui.EaseOut();
                _thumb.BeginAnimation(WidthProperty, new DoubleAnimation(fromW, targetW, TimeSpan.FromMilliseconds(170)) { EasingFunction = ease });
                _tx.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(target, TimeSpan.FromMilliseconds(170)) { EasingFunction = ease });
            }
            else
            {
                _thumb.BeginAnimation(WidthProperty, null);
                _thumb.Width = targetW;
                _tx.BeginAnimation(TranslateTransform.XProperty, null);
                _tx.X = target;
            }
        }

        public void SetEnabled(bool enabled)
        {
            if (_enabled == enabled) return;
            _enabled = enabled;
            BeginAnimation(OpacityProperty, new DoubleAnimation(enabled ? 1.0 : 0.5, TimeSpan.FromMilliseconds(160)));
            Cursor = enabled ? Cursors.Hand : Cursors.Arrow;
        }

        private void OnClick(object sender, MouseButtonEventArgs e)
        {
            if (!_enabled) return;
            double x = e.GetPosition(this).X;
            int idx = _labels.Length - 1;
            for (int i = 0; i < _xs.Length; i++)
            {
                if (x >= _xs[i] && x < _xs[i] + _widths[i]) { idx = i; break; }
            }
            if (idx == _selected) return;
            SetSelected(idx, true);
            var h = SelectionChanged;
            if (h != null) h(idx);
        }
    }

    // The primary action button: compact, solid blue, quick hover tint and a small press.
    public class PillButton : Grid, IThemed
    {
        private readonly Border _fill;
        private readonly TextBlock _label;
        private readonly ScaleTransform _scale = new ScaleTransform(1, 1);
        private readonly SolidColorBrush _fillBrush = new SolidColorBrush(Ui.Color(UiRole.Accent));
        private readonly SolidColorBrush _labelBrush = new SolidColorBrush(Colors.White);
        private readonly Border _shade;
        private bool _hover, _pressed, _active = true;
        private string _style = "start";
        private Color _base, _hoverColor, _pressedColor;

        public event Action Clicked;
        public string Text { get { return _label.Text; } }

        public PillButton()
        {
            Height = 34;
            MinWidth = 112;
            HorizontalAlignment = HorizontalAlignment.Center;
            Background = Brushes.Transparent;
            Cursor = Cursors.Hand;
            // Cheap offset shade behind the button instead of a blur effect: crisp and nearly free to draw.
            _shade = new Border
            {
                CornerRadius = new CornerRadius(8),
                Background = Brushes.Black,
                Opacity = 0,
                Margin = new Thickness(0, 2, 0, 0),
                RenderTransform = _scale,
                RenderTransformOrigin = new Point(0.5, 0.5),
                IsHitTestVisible = false
            };
            Children.Add(_shade);

            _fill = new Border
            {
                CornerRadius = new CornerRadius(8),
                Background = _fillBrush,
                RenderTransform = _scale,
                RenderTransformOrigin = new Point(0.5, 0.5),
                IsHitTestVisible = false
            };
            Children.Add(_fill);

            _label = new TextBlock
            {
                Text = "Start Sharing",
                FontSize = 14, FontWeight = FontWeights.SemiBold, FontFamily = Ui.TextFont,
                Foreground = _labelBrush, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(20, 0, 20, 0), IsHitTestVisible = false
            };
            Children.Add(_label);

            MouseEnter += (s, e) =>
            {
                _hover = true;
                if (_active) { Tint(_hoverColor, 110); _shade.BeginAnimation(UIElement.OpacityProperty, Ui.Anim(0.22, 130)); }
            };
            MouseLeave += (s, e) =>
            {
                _hover = false; _pressed = false;
                if (_active) { Tint(_base, 130); _shade.BeginAnimation(UIElement.OpacityProperty, Ui.Anim(0.16, 150)); }
                AnimateScale(1.0, 150);
            };
            MouseLeftButtonDown += (s, e) =>
            {
                if (!_active) return;
                _pressed = true;
                AnimateScale(0.97, 70);
                CaptureMouse();
            };
            MouseLeftButtonUp += (s, e) =>
            {
                if (!_active) return;
                ReleaseMouseCapture();
                bool wasPressed = _pressed;
                _pressed = false;
                AnimateScale(1.0, 140);
                if (wasPressed && IsMouseOver)
                {
                    var h = Clicked;
                    if (h != null) h();
                }
            };
            Ui.RegisterThemed(this);
            ApplyStyle("start", false);
        }

        private void AnimateScale(double to, int ms)
        {
            if (ms <= 0)
            {
                _scale.BeginAnimation(ScaleTransform.ScaleXProperty, null);
                _scale.BeginAnimation(ScaleTransform.ScaleYProperty, null);
                _scale.ScaleX = to; _scale.ScaleY = to;
                return;
            }
            var e = Ui.EaseOut();
            _scale.BeginAnimation(ScaleTransform.ScaleXProperty, Ui.Anim(to, ms, 0, e));
            _scale.BeginAnimation(ScaleTransform.ScaleYProperty, Ui.Anim(to, ms, 0, e));
        }

        private void Tint(Color to, int ms)
        {
            Color from = _fillBrush.Color;
            _fillBrush.BeginAnimation(SolidColorBrush.ColorProperty, null);
            _fillBrush.Color = to;
            if (ms <= 0) return;
            if (from != to) _fillBrush.BeginAnimation(SolidColorBrush.ColorProperty, new ColorAnimation(from, to, TimeSpan.FromMilliseconds(ms)) { EasingFunction = Ui.EaseOut() });
        }

        private void ShadowOpacity(double to, int ms)
        {
            if (ms <= 0)
            {
                _shade.BeginAnimation(UIElement.OpacityProperty, null);
                _shade.Opacity = to;
                return;
            }
            _shade.BeginAnimation(UIElement.OpacityProperty, Ui.Anim(to, ms));
        }

        private void SetLabelColor(Color c, bool animate)
        {
            Color from = _labelBrush.Color;
            _labelBrush.BeginAnimation(SolidColorBrush.ColorProperty, null);
            _labelBrush.Color = c;
            if (animate && from != c) _labelBrush.BeginAnimation(SolidColorBrush.ColorProperty, new ColorAnimation(from, c, TimeSpan.FromMilliseconds(140)) { EasingFunction = Ui.EaseOut() });
        }

        public void OnThemeChanged(bool animate)
        {
            // Re-read the palette for the current style (blue start, red stop or quiet grey disabled).
            ApplyStyle(_style, animate);
        }

        // style: "start" = blue accent, "stop" = red, "disabled" = quiet grey.
        public void SetStyle(string style)
        {
            ApplyStyle(style, true);
        }

        private void ApplyStyle(string style, bool animate)
        {
            _style = style;
            if (style == "disabled")
            {
                _active = false; Cursor = Cursors.Arrow;
                _base = _hoverColor = _pressedColor = Ui.Color(UiRole.Track);
                Tint(Ui.Color(UiRole.Track), animate ? 150 : 0);
                ShadowOpacity(0, animate ? 100 : 0);
                SetLabelColor(Ui.Color(UiRole.TextTertiary), animate);
                AnimateScale(1.0, animate ? 120 : 0);
            }
            else if (style == "stop")
            {
                _active = true; Cursor = Cursors.Hand;
                _base = Ui.Color(UiRole.Red);
                _hoverColor = Blend(_base, Colors.Black, 0.08);
                _pressedColor = Blend(_base, Colors.Black, 0.18);
                Tint(_hover && IsMouseOver ? _hoverColor : _base, animate ? 160 : 0);
                ShadowOpacity(0.16, animate ? 160 : 0);
                SetLabelColor(Colors.White, animate);
            }
            else
            {
                _active = true; Cursor = Cursors.Hand;
                _base = Ui.Color(UiRole.Accent); _hoverColor = Ui.Color(UiRole.AccentHover); _pressedColor = Ui.Color(UiRole.AccentPressed);
                Tint(_hover && IsMouseOver ? _hoverColor : _base, animate ? 160 : 0);
                ShadowOpacity(0.16, animate ? 160 : 0);
                SetLabelColor(Colors.White, animate);
            }
        }

        private static Color Blend(Color a, Color b, double t)
        {
            return System.Windows.Media.Color.FromRgb((byte)Math.Round(a.R + (b.R - a.R) * t), (byte)Math.Round(a.G + (b.G - a.G) * t), (byte)Math.Round(a.B + (b.B - a.B) * t));
        }

        public void SetLabel(string text, bool animate = true)
        {
            if (_label.Text == text) return;
            _label.Text = text;
            if (animate)
            {
                var fade = new DoubleAnimation(0.4, 1.0, TimeSpan.FromMilliseconds(140)) { EasingFunction = Ui.EaseOut() };
                _label.BeginAnimation(OpacityProperty, fade);
            }
        }
    }

    // Small throughput graph for live sharing: thin accent line over faint guides with a light fill.
    public class Sparkline : FrameworkElement, IThemed
    {
        private readonly List<double> _values = new List<double>();
        private readonly int _capacity;
        private readonly SolidColorBrush _lineBrush = Ui.Brush(UiRole.Accent);
        private readonly SolidColorBrush _dotBrush = Ui.Brush(UiRole.Bg);
        private double _scaleMax = 10;

        public Sparkline(int capacity = 56)
        {
            _capacity = capacity;
            ClipToBounds = true;
            IsHitTestVisible = false;
            Ui.RegisterThemed(this);
        }

        public void OnThemeChanged(bool animate) { InvalidateVisual(); }

        public void Clear() { _values.Clear(); _scaleMax = 10; InvalidateVisual(); }

        public void Push(double mbps)
        {
            if (double.IsNaN(mbps) || double.IsInfinity(mbps) || mbps < 0) mbps = 0;
            _values.Add(mbps);
            while (_values.Count > _capacity) _values.RemoveAt(0);
            double peak = 4;
            foreach (var v in _values) if (v > peak) peak = v;
            double target = peak <= 5 ? 5 : peak <= 10 ? 10 : peak <= 20 ? 20 : peak <= 50 ? 50 : Math.Ceiling(peak / 25.0) * 25.0;
            _scaleMax = target;
            InvalidateVisual();
        }

        protected override void OnRender(DrawingContext dc)
        {
            double w = ActualWidth, h = ActualHeight;
            if (w <= 4 || h <= 4) return;
            Color accent = _lineBrush.Color;

            var guide = new Pen(new SolidColorBrush(System.Windows.Media.Color.FromArgb(22, accent.R, accent.G, accent.B)), 1);
            dc.DrawLine(guide, new Point(0, Math.Round(h * 0.33) + 0.5), new Point(w, Math.Round(h * 0.33) + 0.5));
            dc.DrawLine(guide, new Point(0, Math.Round(h * 0.67) + 0.5), new Point(w, Math.Round(h * 0.67) + 0.5));

            int n = _values.Count;
            if (n < 2) return;

            double top = 4, bottom = h - 4, left = 3, right = w - 7;
            double step = (right - left) / (_capacity - 1);
            var pts = new Point[n];
            double baseX = right - (n - 1) * step;
            for (int i = 0; i < n; i++)
            {
                double v = Math.Min(1.0, _values[i] / _scaleMax);
                pts[i] = new Point(baseX + i * step, bottom - v * (bottom - top));
            }

            var fill = new StreamGeometry();
            using (var ctx = fill.Open())
            {
                ctx.BeginFigure(new Point(pts[0].X, h), true, true);
                ctx.LineTo(pts[0], false, false);
                AppendCurve(ctx, pts);
                ctx.LineTo(new Point(pts[n - 1].X, h), false, false);
            }
            fill.Freeze();
            var fillBrush = new LinearGradientBrush(System.Windows.Media.Color.FromArgb(44, accent.R, accent.G, accent.B), System.Windows.Media.Color.FromArgb(0, accent.R, accent.G, accent.B), 90);
            fillBrush.Freeze();
            dc.DrawGeometry(fillBrush, null, fill);

            var line = new StreamGeometry();
            using (var ctx = line.Open())
            {
                ctx.BeginFigure(pts[0], false, false);
                AppendCurve(ctx, pts);
            }
            line.Freeze();
            var pen = new Pen(_lineBrush, 1.8) { LineJoin = PenLineJoin.Round, StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round };
            dc.DrawGeometry(null, pen, line);

            var last = pts[n - 1];
            var dotPen = new Pen(_lineBrush, 1.7);
            dc.DrawEllipse(_dotBrush, dotPen, last, 3.1, 3.1);
        }

        private static void AppendCurve(StreamGeometryContext ctx, Point[] p)
        {
            int n = p.Length;
            for (int i = 0; i < n - 1; i++)
            {
                Point p0 = i > 0 ? p[i - 1] : p[i];
                Point p1 = p[i];
                Point p2 = p[i + 1];
                Point p3 = i + 2 < n ? p[i + 2] : p2;
                var c1 = new Point(p1.X + (p2.X - p0.X) / 6.0, p1.Y + (p2.Y - p0.Y) / 6.0);
                var c2 = new Point(p2.X - (p3.X - p1.X) / 6.0, p2.Y - (p3.Y - p1.Y) / 6.0);
                ctx.BezierTo(c1, c2, p2, true, true);
            }
        }
    }

    // Large centred connection picture: monitor, cable or Wi-Fi waves, phone. Drawn as vectors so it
    // stays crisp at every size and recolours with the theme.
    public class ConnectionDiagram : FrameworkElement, IThemed
    {
        private readonly SolidColorBrush _stroke = Ui.Brush(UiRole.Diagram);
        private readonly SolidColorBrush _fill = Ui.Brush(UiRole.DiagramFill);
        private int _mode; // 0 = USB cable, 1 = Wi-Fi
        private int _shownMode;

        public ConnectionDiagram()
        {
            Width = 326;
            Height = 76;
            IsHitTestVisible = false;
            Ui.RegisterThemed(this);
        }

        public void OnThemeChanged(bool animate) { InvalidateVisual(); }

        public void SetMode(StreamMode mode, bool animate)
        {
            _mode = mode == StreamMode.Usb ? 0 : 1;
            if (!animate)
            {
                _shownMode = _mode;
                InvalidateVisual();
                return;
            }
            // A short fade covers the switch between the cable and the Wi-Fi waves.
            if (_shownMode == _mode && Opacity >= 1) { InvalidateVisual(); return; }
            _shownMode = _mode;
            InvalidateVisual();
            BeginAnimation(OpacityProperty, new DoubleAnimation(0.25, 1.0, TimeSpan.FromMilliseconds(200)) { EasingFunction = Ui.EaseOut() });
        }

        protected override void OnRender(DrawingContext dc)
        {
            double w = ActualWidth, h = ActualHeight;
            if (w < 40 || h < 20) return;
            double cx = w / 2.0;
            double cy = h / 2.0;
            var pen = new Pen(_stroke, 2.6) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round, LineJoin = PenLineJoin.Round };
            var thin = new Pen(_stroke, 2.4) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round, LineJoin = PenLineJoin.Round };

            // Monitor on the left: rounded screen, short neck and a flat foot.
            dc.DrawRoundedRectangle(_fill, pen, new Rect(cx - 145, cy - 29, 74, 42), 5, 5);
            dc.DrawRoundedRectangle(_stroke, null, new Rect(cx - 111, cy + 13, 6, 10), 1.2, 1.2);
            dc.DrawRoundedRectangle(_stroke, null, new Rect(cx - 123, cy + 23, 30, 3.6), 1.8, 1.8);

            // Phone on the right: tall rounded outline with speaker and home marks.
            dc.DrawRoundedRectangle(_fill, pen, new Rect(cx + 88, cy - 29, 32, 58), 7, 7);
            dc.DrawLine(thin, new Point(cx + 99, cy - 22.5), new Point(cx + 109, cy - 22.5));
            dc.DrawLine(thin, new Point(cx + 100.5, cy + 22), new Point(cx + 107.5, cy + 22));

            if (_shownMode == 0)
            {
                // USB cable: plug, thin wire, plug.
                double y = cy;
                dc.DrawLine(thin, new Point(cx - 39, y), new Point(cx + 43, y));
                DrawUsbPlug(dc, pen, new Point(cx - 39, y), -1);
                DrawUsbPlug(dc, pen, new Point(cx + 43, y), 1);
            }
            else
            {
                // Wi-Fi: three arcs on both sides of the Wi-Fi symbol.
                double mid = cx + 2;
                for (int side = -1; side <= 1; side += 2)
                {
                    for (int i = 0; i < 3; i++)
                    {
                        double r = 22 + i * 11;
                        double half = 24 * Math.PI / 180.0;
                        var arc = new StreamGeometry();
                        using (var ctx = arc.Open())
                        {
                            Point start, end;
                            if (side < 0)
                            {
                                start = new Point(mid - r * Math.Cos(half), cy - r * Math.Sin(half));
                                end = new Point(mid - r * Math.Cos(half), cy + r * Math.Sin(half));
                                ctx.BeginFigure(start, false, false);
                                ctx.ArcTo(end, new Size(r, r), 0, false, SweepDirection.Counterclockwise, true, false);
                            }
                            else
                            {
                                start = new Point(mid + r * Math.Cos(half), cy - r * Math.Sin(half));
                                end = new Point(mid + r * Math.Cos(half), cy + r * Math.Sin(half));
                                ctx.BeginFigure(start, false, false);
                                ctx.ArcTo(end, new Size(r, r), 0, false, SweepDirection.Clockwise, true, false);
                            }
                        }
                        arc.Freeze();
                        dc.DrawGeometry(null, thin, arc);
                    }
                }
                // Centre Wi-Fi symbol: two arcs and a dot.
                double baseY = cy + 9;
                for (int i = 0; i < 2; i++)
                {
                    double r = 9 + i * 8;
                    double half = 46 * Math.PI / 180.0;
                    var arc = new StreamGeometry();
                    using (var ctx = arc.Open())
                    {
                        Point start = new Point(mid - r * Math.Sin(half), baseY - r * Math.Cos(half));
                        Point end = new Point(mid + r * Math.Sin(half), baseY - r * Math.Cos(half));
                        ctx.BeginFigure(start, false, false);
                        ctx.ArcTo(end, new Size(r, r), 0, false, SweepDirection.Clockwise, true, false);
                    }
                    arc.Freeze();
                    dc.DrawGeometry(null, thin, arc);
                }
                dc.DrawEllipse(_stroke, null, new Point(mid, baseY), 2.5, 2.5);
            }
        }

        private void DrawUsbPlug(DrawingContext dc, Pen pen, Point join, int dir)
        {
            // join is where the wire meets the plug body; dir = -1 for the left plug, +1 for the right plug.
            const double bodyW = 14, bodyH = 13, tipW = 9, tipH = 8;
            double bx = dir < 0 ? join.X - bodyW : join.X;
            Rect body = new Rect(bx, join.Y - bodyH / 2.0, bodyW, bodyH);
            dc.DrawRoundedRectangle(_fill, null, body, 3, 3);
            dc.DrawRoundedRectangle(null, pen, body, 3, 3);
            double tx = dir < 0 ? bx - tipW : bx + bodyW;
            Rect tip = new Rect(tx, join.Y - tipH / 2.0, tipW, tipH);
            dc.DrawRoundedRectangle(_fill, null, tip, 2, 2);
            dc.DrawRoundedRectangle(null, pen, tip, 2, 2);
        }
    }
}
