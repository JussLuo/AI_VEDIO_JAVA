[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ProjectId,

    [string]$WorkflowId,

    [Parameter(Mandatory = $true)]
    [string]$FilePath,

    [string]$ApiBaseUrl = 'http://127.0.0.1:8080',

    [string]$ExpectedRevision
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$script:Utf8 = New-Object System.Text.UTF8Encoding($false)
$script:ApiClient = $null
[Console]::OutputEncoding = $script:Utf8

function Get-Field($Value, [string]$Name) {
    $property = $Value.PSObject.Properties[$Name]
    if ($null -eq $property) {
        return $null
    }
    return ,$property.Value
}

function Assert-Object($Value, [string]$Label) {
    if ($null -eq $Value -or $Value -isnot [PSCustomObject]) {
        throw ($Label + '必须是 JSON 对象')
    }
}

function Assert-Fields($Value, [string[]]$Allowed, [string]$Label) {
    Assert-Object $Value $Label
    foreach ($property in $Value.PSObject.Properties) {
        if ($Allowed -cnotcontains $property.Name) {
            throw ($Label + '包含不支持的字段；请只保留创作输入，不包含运行结果或秘密')
        }
    }
}

function Assert-Text($Value, [string]$Label, [int]$Maximum) {
    if ($Value -isnot [string] -or $Value.Length -gt $Maximum) {
        throw ($Label + '必须是文本且不能超过 ' + $Maximum + ' 字符')
    }
}

function Assert-Key($Value, [string]$Label) {
    if ($Value -isnot [string] -or $Value -cnotmatch '\A[A-Za-z0-9_-]{1,80}\z') {
        throw ($Label + '只能包含 1 到 80 个字母、数字、下划线或连字符')
    }
}

function Assert-Number($Value, [string]$Label) {
    $numeric = $Value -is [int] -or $Value -is [long] -or $Value -is [double] -or $Value -is [decimal]
    if (-not $numeric -or [double]::IsNaN([double]$Value) -or [double]::IsInfinity([double]$Value)) {
        throw ($Label + '必须是有限数')
    }
}

function Assert-ImageModelSelection($Config) {
    $provider = Get-Field $Config 'provider'
    $model = Get-Field $Config 'model'
    if ($null -eq $provider -and $null -eq $model) {
        return
    }
    if ($provider -isnot [string] -or $provider -cnotin @('openai', 'replicate', 'relay') -or
            $model -isnot [string] -or [string]::IsNullOrWhiteSpace($model) -or $model.Length -gt 128) {
        throw '图片提供商和模型必须同时提供有效的非空值，或同时使用缺省值'
    }
    if ($provider -ceq 'openai') {
        if ($model -cnotin @('gpt-image-2', 'gpt-image-2-2026-04-21')) {
            throw 'GPT-Image-2 图片模型选择无效'
        }
    } elseif ($provider -ceq 'relay') {
        if ($model -cnotin @(
                'gpt-image-2', 'gpt-image-2-2026-04-21',
                'gpt-image-2.5-flare', 'gpt-image-2.6-flare',
                'gpt-image-2.5-sunburst', 'gpt-image-2.6-sunburst')) {
            throw '中转站图片模型选择无效'
        }
    } elseif ($model -cnotmatch '\A[A-Za-z0-9][A-Za-z0-9._-]{0,63}/[A-Za-z0-9][A-Za-z0-9._-]{0,63}\z') {
        throw 'Replicate 图片模型名称须为有效的拥有者与模型名'
    }
}

function Get-ExactRevision($Value, [bool]$FromParameter) {
    $revision = 0L
    if ($FromParameter) {
        if ($Value -isnot [string] -or $Value -cnotmatch '\A[1-9][0-9]{0,18}\z' -or
                -not [long]::TryParse($Value, [ref]$revision)) {
            throw '期望版本必须是有效的正整数，不能使用小数或指数形式'
        }
    } else {
        if ($Value -isnot [int] -and $Value -isnot [long]) {
            throw 'JSON 的期望版本必须是数值整数，不能使用字符串或小数'
        }
        $revision = [long]$Value
    }
    if ($revision -lt 1 -or $revision -ge [long]::MaxValue) {
        throw '期望版本必须在 1 到 9223372036854775806 之间'
    }
    return $revision
}

function Get-LocalApiUri([string]$Value) {
    $uri = $null
    if ($Value.Length -gt 2048 -or -not [Uri]::TryCreate($Value, [UriKind]::Absolute, [ref]$uri)) {
        throw 'API 地址必须是有效的本机 HTTP 或 HTTPS 地址'
    }
    $address = $null
    $hostValue = $uri.DnsSafeHost
    $loopback = $hostValue -ieq 'localhost'
    if ([Net.IPAddress]::TryParse($hostValue, [ref]$address)) {
        $loopback = [Net.IPAddress]::IsLoopback($address)
    }
    if ($uri.Scheme -notin @('http', 'https') -or -not $loopback -or
            $uri.UserInfo -ne '' -or $uri.Query -ne '' -or $uri.Fragment -ne '') {
        throw 'API 地址仅允许 localhost、127 回环地址或 ::1 的 HTTP/HTTPS，且不得包含鉴权、查询或片段'
    }
    return $uri
}

function Read-GraphFile([string]$Path) {
    if ($Path.StartsWith('\\') -or $Path.StartsWith('//')) {
        throw '工作流文件必须保存在本机文件系统'
    }
    try {
        $item = Get-Item -LiteralPath $Path -ErrorAction Stop
        if ($item -isnot [IO.FileInfo] -or $item.FullName.StartsWith('\\')) {
            throw '文件路径无效'
        }
        if ($item.Length -gt 5 * 1024 * 1024) {
            throw '工作流 JSON 文件不能超过 5 MiB'
        }
        $bytes = [IO.File]::ReadAllBytes($item.FullName)
    } catch {
        if ($_.Exception.Message -eq '工作流 JSON 文件不能超过 5 MiB') {
            throw $_.Exception.Message
        }
        throw '工作流文件不存在或不可读取，请提供本机文件路径'
    }
    if ($bytes.Length -gt 5 * 1024 * 1024) {
        throw '工作流 JSON 文件不能超过 5 MiB'
    }
    try {
        $strictUtf8 = New-Object System.Text.UTF8Encoding($false, $true)
        $text = $strictUtf8.GetString($bytes).TrimStart([char]0xFEFF)
        return ,(ConvertFrom-Json -InputObject $text)
    } catch {
        throw '工作流文件必须是有效的 UTF-8 JSON'
    }
}

function Normalize-Graph($GraphFile) {
    Assert-Fields $GraphFile @('schemaVersion', 'expectedRevision', 'name', 'viewport', 'nodes', 'edges') '工作流'
    $schemaVersion = Get-Field $GraphFile 'schemaVersion'
    if (($schemaVersion -isnot [int] -and $schemaVersion -isnot [long]) -or $schemaVersion -ne 1) {
        throw '工作流 schemaVersion 仅支持数值整数 1'
    }
    $name = Get-Field $GraphFile 'name'
    Assert-Text $name '工作流名称' 255
    if ([string]::IsNullOrWhiteSpace($name)) {
        throw '工作流名称不能为空'
    }
    $viewport = Get-Field $GraphFile 'viewport'
    Assert-Fields $viewport @('x', 'y', 'zoom') '视口'
    foreach ($axis in @('x', 'y', 'zoom')) {
        Assert-Number (Get-Field $viewport $axis) '视口坐标或缩放'
    }
    if ($viewport.zoom -lt 0.1 -or $viewport.zoom -gt 4) {
        throw '视口缩放必须在 0.1 到 4 之间'
    }
    $fileNodes = Get-Field $GraphFile 'nodes'
    $fileEdges = Get-Field $GraphFile 'edges'
    if ($fileNodes -isnot [array] -or $fileEdges -isnot [array]) {
        throw '工作流必须提供 nodes 和 edges 数组'
    }
    if ($fileNodes.Count -gt 200 -or $fileEdges.Count -gt 1000) {
        throw '工作流最多保存 200 个节点和 1000 条连线'
    }
    $nodeTypes = @('BRIEF', 'CHARACTER', 'STORY', 'BACKGROUND', 'ART_STYLE', 'SHOT', 'IMAGE', 'VIDEO', 'RENDER')
    $nodes = New-Object 'System.Collections.Generic.List[object]'
    $nodeKeys = New-Object 'System.Collections.Generic.HashSet[string]'
    foreach ($node in $fileNodes) {
        Assert-Fields $node @('id', 'type', 'title', 'content', 'position', 'config') '节点'
        $id = Get-Field $node 'id'
        Assert-Key $id '节点标识'
        if (-not $nodeKeys.Add($id)) {
            throw '节点标识重复'
        }
        $type = Get-Field $node 'type'
        if ($type -isnot [string] -or $nodeTypes -cnotcontains $type) {
            throw '节点类型不支持'
        }
        $title = Get-Field $node 'title'
        Assert-Text $title '节点标题' 255
        $content = Get-Field $node 'content'
        if ($null -eq $content) {
            $content = ''
        }
        Assert-Text $content '节点正文' 10000
        $position = Get-Field $node 'position'
        Assert-Fields $position @('x', 'y') '节点坐标'
        Assert-Number (Get-Field $position 'x') '节点横坐标'
        Assert-Number (Get-Field $position 'y') '节点纵坐标'
        $config = Get-Field $node 'config'
        if ($null -eq $config) {
            $config = [PSCustomObject]@{}
        }
        $allowedConfig = @()
        switch -CaseSensitive ($type) {
            'SHOT' {
                $allowedConfig = @('shotNumber', 'visualDescription', 'videoPrompt', 'durationSeconds')
            }
            'IMAGE' {
                $allowedConfig = @(
                    'resolution', 'aspectRatio', 'outputFormat', 'assetId', 'referenceAssetIds', 'provider', 'model')
            }
            'VIDEO' {
                $allowedConfig = @('model', 'durationSeconds', 'resolution', 'aspectRatio', 'generateAudio', 'seed')
            }
        }
        Assert-Fields $config $allowedConfig '节点配置'
        if ($type -ceq 'IMAGE') {
            Assert-ImageModelSelection $config
        }
        foreach ($property in $config.PSObject.Properties) {
            $value = $property.Value
            if ($null -eq $value) {
                continue
            }
            if ($property.Name -ceq 'referenceAssetIds') {
                if ($value -isnot [array] -or $value.Count -gt 14) {
                    throw '参考图标识必须是最多 14 个标识的数组'
                }
                foreach ($assetId in $value) {
                    Assert-Key $assetId '参考图标识'
                }
            } elseif ($value -is [string]) {
                Assert-Text $value '节点配置文本' 10000
            } elseif ($value -isnot [bool]) {
                Assert-Number $value '节点配置数值'
            }
        }
        [void]$nodes.Add([ordered]@{
            id = $id
            type = $type
            title = $title
            content = $content
            position = $position
            config = $config
        })
    }
    $edges = New-Object 'System.Collections.Generic.List[object]'
    $edgeKeys = New-Object 'System.Collections.Generic.HashSet[string]'
    foreach ($edge in $fileEdges) {
        Assert-Fields $edge @('id', 'source', 'target', 'sourceHandle', 'targetHandle') '连线'
        foreach ($key in @('id', 'source', 'target')) {
            Assert-Key (Get-Field $edge $key) '连线标识或端点'
        }
        if (-not $edgeKeys.Add($edge.id)) {
            throw '连线标识重复'
        }
        $sourceHandle = Get-Field $edge 'sourceHandle'
        $targetHandle = Get-Field $edge 'targetHandle'
        if ($null -ne $sourceHandle -and $sourceHandle -cnotin @('', 'context', 'image', 'video')) {
            throw '连线输出端口不支持'
        }
        if ($null -ne $targetHandle -and
                $targetHandle -cnotin @('', 'context', 'referenceImage', 'firstFrame', 'lastFrame', 'video')) {
            throw '连线输入端口不支持'
        }
        [void]$edges.Add([ordered]@{
            id = $edge.id
            source = $edge.source
            target = $edge.target
            sourceHandle = $sourceHandle
            targetHandle = $targetHandle
        })
    }
    return [ordered]@{
        schemaVersion = 1
        name = $name
        viewport = $viewport
        nodes = $nodes.ToArray()
        edges = $edges.ToArray()
    }
}

function Invoke-WorkflowApi([string]$Method, [string]$Path, $Body = $null) {
    $request = New-Object System.Net.Http.HttpRequestMessage
    $request.Method = New-Object System.Net.Http.HttpMethod($Method)
    $request.RequestUri = [Uri]($script:ApiRoot + $Path)
    $response = $null
    try {
        if ($null -ne $Body) {
            $text = ConvertTo-Json -InputObject $Body -Depth 30 -Compress
            $request.Content = New-Object System.Net.Http.StringContent($text, $script:Utf8, 'application/json')
        }
        try {
            $response = $script:ApiClient.SendAsync($request).GetAwaiter().GetResult()
        } catch {
            throw '本机 API 连接失败，请确认后端已启动且地址与端口正确'
        }
        $status = [int]$response.StatusCode
        if (-not $response.IsSuccessStatusCode) {
            if ($status -eq 409) {
                throw '工作流版本已变化（HTTP 409），请读取最新版并重新规划后传入期望版本；本次未重试'
            }
            if ($status -eq 400) {
                throw '后端校验未通过（HTTP 400），请检查完整图、节点配置和连线'
            }
            if ($status -eq 404) {
                throw '项目或工作流不存在（HTTP 404）'
            }
            throw ('本机 API 请求失败（HTTP ' + $status + '），请检查后端状态')
        }
        try {
            $text = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
            return ,(ConvertFrom-Json -InputObject $text)
        } catch {
            throw '本机 API 未返回有效的 JSON，导入已停止'
        }
    } finally {
        if ($null -ne $response) {
            $response.Dispose()
        }
        $request.Dispose()
    }
}

try {
    Assert-Key $ProjectId '项目标识'
    if (-not [string]::IsNullOrWhiteSpace($WorkflowId)) {
        Assert-Key $WorkflowId '工作流标识'
    }
    $apiUri = Get-LocalApiUri $ApiBaseUrl
    $script:ApiRoot = $apiUri.AbsoluteUri.TrimEnd('/')
    $graphFile = Read-GraphFile $FilePath
    $graph = Normalize-Graph $graphFile
    $fileRevision = $null
    if ($null -ne $graphFile.PSObject.Properties['expectedRevision']) {
        $fileRevision = Get-ExactRevision (Get-Field $graphFile 'expectedRevision') $false
    }
    $parameterRevision = $null
    if ($PSBoundParameters.ContainsKey('ExpectedRevision')) {
        $parameterRevision = Get-ExactRevision $ExpectedRevision $true
    }
    Add-Type -AssemblyName System.Net.Http
    $handler = New-Object System.Net.Http.HttpClientHandler
    $handler.AllowAutoRedirect = $false
    $handler.UseProxy = $false
    $script:ApiClient = New-Object System.Net.Http.HttpClient($handler)
    $script:ApiClient.Timeout = [TimeSpan]::FromSeconds(30)
    [void](Invoke-WorkflowApi 'GET' ('/api/projects/' + $ProjectId + '/workflows'))
    if ([string]::IsNullOrWhiteSpace($WorkflowId)) {
        $current = Invoke-WorkflowApi 'POST' ('/api/projects/' + $ProjectId + '/workflows') @{ name = $graph.name }
        $WorkflowId = Get-Field $current 'id'
        Assert-Key $WorkflowId '返回的工作流标识'
        $revision = Get-ExactRevision (Get-Field $current 'revision') $false
    } else {
        $current = Invoke-WorkflowApi 'GET' ('/api/workflows/' + $WorkflowId)
        if ((Get-Field $current 'projectId') -cne $ProjectId) {
            throw '工作流不属于指定项目，导入已停止'
        }
        if ($null -ne $parameterRevision) {
            $revision = $parameterRevision
        } elseif ($null -ne $fileRevision) {
            $revision = $fileRevision
        } else {
            $revision = Get-ExactRevision (Get-Field $current 'revision') $false
        }
    }
    $graph['expectedRevision'] = $revision
    $saved = Invoke-WorkflowApi 'POST' ('/api/workflows/' + $WorkflowId + '/imports') $graph
    $summary = [ordered]@{
        id = $saved.id
        name = $saved.name
        revision = $saved.revision
        nodeCount = $saved.nodes.Count
        edgeCount = $saved.edges.Count
        pageUrl = 'http://127.0.0.1:5173/?project=' + $ProjectId + '&workflow=' + $WorkflowId
    }
    [Console]::WriteLine((ConvertTo-Json -InputObject $summary -Depth 4))
} catch {
    [Console]::Error.WriteLine('导入工作流失败：' + $_.Exception.Message)
    exit 1
} finally {
    if ($null -ne $script:ApiClient) {
        $script:ApiClient.Dispose()
    }
}
