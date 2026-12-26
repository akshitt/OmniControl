using System.Drawing;
using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;

namespace WatchPadReceiver;

public static class TrayIconFactory
{
    [DllImport("user32.dll", CharSet = CharSet.Auto)]
    private static extern bool DestroyIcon(IntPtr handle);

    public static Icon CreateStatusIcon(ConnectionState state, bool isPaused)
    {
        Color ringColor;
        Color dotColor;

        if (isPaused)
        {
            ringColor = Color.FromArgb(100, 116, 139); // Slate
            dotColor = Color.FromArgb(148, 163, 184);
        }
        else
        {
            switch (state)
            {
                case ConnectionState.Connected:
                    ringColor = Color.FromArgb(56, 189, 248);  // Sky cyan
                    dotColor = Color.FromArgb(34, 197, 94);    // Emerald green
                    break;
                case ConnectionState.BluetoothUnavailable:
                    ringColor = Color.FromArgb(148, 163, 184);
                    dotColor = Color.FromArgb(239, 68, 68);    // Red
                    break;
                default:
                    ringColor = Color.FromArgb(100, 116, 139);
                    dotColor = Color.FromArgb(245, 158, 11);   // Amber
                    break;
            }
        }

        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);

            // Dark watch-face circle
            using var bgBrush = new SolidBrush(Color.FromArgb(15, 23, 42));
            g.FillEllipse(bgBrush, 2, 2, 28, 28);

            // Outer bezel ring
            using var ringPen = new Pen(ringColor, 2.5f);
            g.DrawEllipse(ringPen, 3, 3, 26, 26);

            // Minimal cursor pointer glyph in center
            PointF[] cursor =
            {
                new(12f, 9f),
                new(12f, 22f),
                new(15.5f, 18.8f),
                new(20.5f, 18.8f)
            };
            using var cursorBrush = new SolidBrush(Color.FromArgb(248, 250, 252));
            g.FillPolygon(cursorBrush, cursor);

            // Status indicator dot at bottom-right
            using var dotBorder = new SolidBrush(Color.FromArgb(15, 23, 42));
            g.FillEllipse(dotBorder, 20, 20, 11, 11);
            using var dotBrush = new SolidBrush(dotColor);
            g.FillEllipse(dotBrush, 21.5f, 21.5f, 8, 8);
        }

        IntPtr hIcon = bmp.GetHicon();
        try
        {
            using Icon temp = Icon.FromHandle(hIcon);
            return (Icon)temp.Clone();
        }
        finally
        {
            DestroyIcon(hIcon);
        }
    }
}
