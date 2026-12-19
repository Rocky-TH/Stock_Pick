# 从 vector 图标（108 viewport）渲染各密度 legacy PNG 与预览图。
# 坐标与 app/src/main/res/drawable/ic_launcher_foreground.xml 保持一致：
# adaptive icon 的可见区域是 108 视口中心 72×72，legacy 图按同一区域放大绘制，
# 保证桌面（legacy）与自适应遮罩下是同一个观感。改图形时两处一起改。
param(
    [string]$Root = "D:\Project\stock_pick",
    [string]$PreviewDir = "D:\Project\stock_pick\docs"
)

Add-Type -AssemblyName System.Drawing

$UpLight = [System.Drawing.Color]::FromArgb(255, 255, 91, 96)
$UpDark = [System.Drawing.Color]::FromArgb(255, 211, 36, 42)
$UpTop = [System.Drawing.Color]::FromArgb(255, 255, 106, 110)
$WickTop = [System.Drawing.Color]::FromArgb(255, 255, 138, 143)
$WickBottom = [System.Drawing.Color]::FromArgb(255, 176, 32, 38)
$BgStart = [System.Drawing.Color]::FromArgb(255, 20, 23, 28)
$BgEnd = [System.Drawing.Color]::FromArgb(255, 20, 23, 28)
$Glow = [System.Drawing.Color]::FromArgb(51, 224, 53, 58)
$GlowEdge = [System.Drawing.Color]::FromArgb(0, 224, 53, 58)
$White = [System.Drawing.Color]::White

function New-RoundedPath([float]$x, [float]$y, [float]$w, [float]$h, [float]$r) {
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $d = $r * 2
    $p.AddArc($x, $y, $d, $d, 180, 90)
    $p.AddArc($x + $w - $d, $y, $d, $d, 270, 90)
    $p.AddArc($x + $w - $d, $y + $h - $d, $d, $d, 0, 90)
    $p.AddArc($x, $y + $h - $d, $d, $d, 90, 90)
    $p.CloseFigure()
    return $p
}

function Draw-Icon {
    param([int]$Size, [bool]$Round, [string]$Path)

    $bmp = New-Object System.Drawing.Bitmap($Size, $Size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $g.Clear([System.Drawing.Color]::Transparent)

    # 底板：圆角方或圆形
    $pad = 0.0
    if ($Round) {
        $shape = New-Object System.Drawing.Drawing2D.GraphicsPath
        $shape.AddEllipse(0, 0, $Size, $Size)
    } else {
        $shape = New-RoundedPath 0 0 $Size $Size ([float]($Size * 0.235))
    }
    $g.SetClip($shape)

    $rect = New-Object System.Drawing.RectangleF(0, 0, $Size, $Size)
    $bg = New-Object System.Drawing.Drawing2D.LinearGradientBrush($rect, $BgStart, $BgEnd, [System.Drawing.Drawing2D.LinearGradientMode]::ForwardDiagonal)
    $g.FillRectangle($bg, $rect)

    # 右上红光
    $glowPath = New-Object System.Drawing.Drawing2D.GraphicsPath
    $gr = [float]($Size * 0.58)
    $glowPath.AddEllipse([float]($Size * 0.78 - $gr), [float]($Size * 0.17 - $gr), $gr * 2, $gr * 2)
    $pgb = New-Object System.Drawing.Drawing2D.PathGradientBrush($glowPath)
    $pgb.CenterColor = $Glow
    $pgb.SurroundColors = @($GlowEdge)
    $g.FillPath($pgb, $glowPath)

    # 108 视口的中心 72 区域映射到整张图
    $s = $Size / 72.0
    $ox = 18.0
    $oy = 18.0
    # 与 ic_launcher_foreground.xml 的 group 缩放保持一致
    $zoom = 0.88
    $cx = 54.0
    $cy = 54.0
    $mapX = { param($v) [float](($cx + ($v - $cx) * $zoom - $ox) * $s) }
    $mapY = { param($v) [float](($cy + ($v - $cy) * $zoom - $oy) * $s) }
    $mapL = { param($v) [float]($v * $zoom * $s) }

    $wicks = @(
        @{ X = 37.5; TopA = 57; TopB = 62; BotA = 78; BotB = 81 },
        @{ X = 53.5; TopA = 49; TopB = 54; BotA = 78; BotB = 81 },
        @{ X = 69.5; TopA = 43; TopB = 48; BotA = 78; BotB = 81 }
    )
    foreach ($w in $wicks) {
        $penTop = New-Object System.Drawing.Pen($WickTop, (& $mapL 1.8))
        $penTop.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
        $penTop.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
        $g.DrawLine($penTop, [float]((& $mapX $w.X)), (& $mapY $w.TopA), [float]((& $mapX $w.X)), (& $mapY $w.TopB))
        $penBot = New-Object System.Drawing.Pen($WickBottom, (& $mapL 1.8))
        $penBot.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
        $penBot.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
        $g.DrawLine($penBot, [float]((& $mapX $w.X)), (& $mapY $w.BotA), [float]((& $mapX $w.X)), (& $mapY $w.BotB))
        $penTop.Dispose()
        $penBot.Dispose()
    }

    $bars = @(
        @{ X = 32; Y = 62; W = 11; H = 16; Top = $UpLight },
        @{ X = 48; Y = 54; W = 11; H = 24; Top = $UpLight },
        @{ X = 64; Y = 48; W = 11; H = 30; Top = $UpTop }
    )
    foreach ($b in $bars) {
        $r = New-Object System.Drawing.RectangleF((& $mapX $b.X), (& $mapY $b.Y), (& $mapL $b.W), (& $mapL $b.H))
        if ($r.Height -lt 1) { $r.Height = 1 }
        $br = New-Object System.Drawing.Drawing2D.LinearGradientBrush($r, $b.Top, $UpDark, [System.Drawing.Drawing2D.LinearGradientMode]::Vertical)
        $g.FillRectangle($br, $r)
        $br.Dispose()
    }

    # 白色折线 + 箭头（两羽开口 90°，与矢量图一致）
    $penLine = New-Object System.Drawing.Pen($White, (& $mapL 4.2))
    $penLine.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $penLine.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    $penLine.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
    $pts = @(
        (New-Object System.Drawing.PointF((& $mapX 28), (& $mapY 48))),
        (New-Object System.Drawing.PointF((& $mapX 42), (& $mapY 34))),
        (New-Object System.Drawing.PointF((& $mapX 57), (& $mapY 40))),
        (New-Object System.Drawing.PointF((& $mapX 71), (& $mapY 26)))
    )
    $g.DrawLines($penLine, [System.Drawing.PointF[]]$pts)

    $penHead = New-Object System.Drawing.Pen($White, (& $mapL 4.2))
    $penHead.StartCap = [System.Drawing.Drawing2D.LineCap]::Flat
    $penHead.EndCap = [System.Drawing.Drawing2D.LineCap]::Flat
    $head = @(
        (New-Object System.Drawing.PointF((& $mapX 73.5), (& $mapY 23.5))),
        (New-Object System.Drawing.PointF((& $mapX 69.9), (& $mapY 32.7))),
        (New-Object System.Drawing.PointF((& $mapX 64.3), (& $mapY 27.1)))
    )
    $g.FillPolygon([System.Drawing.Brushes]::White, [System.Drawing.PointF[]]$head)
    $penLine.Dispose()

    $g.ResetClip()
    $bg.Dispose()
    $pgb.Dispose()
    $glowPath.Dispose()
    $shape.Dispose()
    $g.Dispose()
    $bmp.Save($Path, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    Write-Output "wrote $Path"
}

$densities = @(
    @{ Name = "mdpi"; Size = 48 },
    @{ Name = "hdpi"; Size = 72 },
    @{ Name = "xhdpi"; Size = 96 },
    @{ Name = "xxhdpi"; Size = 144 },
    @{ Name = "xxxhdpi"; Size = 192 }
)

foreach ($d in $densities) {
    $dir = Join-Path $Root "app\src\main\res\mipmap-$($d.Name)"
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    Draw-Icon -Size $d.Size -Round $false -Path (Join-Path $dir "ic_launcher.png")
    Draw-Icon -Size $d.Size -Round $true -Path (Join-Path $dir "ic_launcher_round.png")
}

New-Item -ItemType Directory -Force -Path $PreviewDir | Out-Null
Draw-Icon -Size 1024 -Round $false -Path (Join-Path $PreviewDir "preview-m15-icon-1024.png")
Draw-Icon -Size 1024 -Round $true -Path (Join-Path $PreviewDir "preview-m15-icon-round-1024.png")
