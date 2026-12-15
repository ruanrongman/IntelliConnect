<#
.SYNOPSIS
    Migrate IntelliConnect knowledge base & knowledge graph vectors from ChromaDB to Qdrant.

.DESCRIPTION
    Reads all points (embeddings, documents, metadatas) from a ChromaDB collection
    (default: knowledge_chat, which stores both knowledge base document chunks with
    productId/fileName and knowledge graph node embeddings with kgProductId/kgNodeId),
    creates the target Qdrant collection and keyword payload indexes if needed, and
    upserts all points idempotently with deterministic UUIDs.

.EXAMPLE
    .\scripts\migrate-chroma-to-qdrant.ps1 -DryRun
    .\scripts\migrate-chroma-to-qdrant.ps1 -ChromaUrl http://127.0.0.1:8000 -QdrantUrl http://127.0.0.1:6333
#>
param(
    [string]$ChromaUrl = "http://127.0.0.1:8000",
    [string]$QdrantUrl = "http://127.0.0.1:6333",
    [string]$QdrantApiKey = "",
    [string]$CollectionName = "knowledge_chat",
    [string]$PayloadTextKey = "text_segment",
    [int]$BatchSize = 100,
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$ChromaUrl = $ChromaUrl.TrimEnd("/")
$QdrantUrl = $QdrantUrl.TrimEnd("/")

function ConvertTo-DeterministicUuid([string]$RawId) {
    $parsed = [Guid]::Empty
    if ([Guid]::TryParse($RawId, [ref]$parsed)) {
        return $parsed.ToString()
    }
    $md5 = [System.Security.Cryptography.MD5]::Create()
    try {
        $bytes = $md5.ComputeHash([System.Text.Encoding]::UTF8.GetBytes("intelliconnect:$RawId"))
        return ([Guid]::new($bytes)).ToString()
    }
    finally {
        $md5.Dispose()
    }
}

function Read-ChromaBatch([string]$Uri, [string]$Body) {
    $response = Invoke-WebRequest -UseBasicParsing -Method Post -Uri $Uri `
        -ContentType "application/json" -Body $Body
    # ChromaDB returns UTF-8 JSON even when Content-Type has no charset.
    $json = [System.Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray())
    return ConvertFrom-Json -InputObject $json
}

$qdrantHeaders = @{ "Content-Type" = "application/json" }
if (-not [string]::IsNullOrWhiteSpace($QdrantApiKey)) {
    $qdrantHeaders["api-key"] = $QdrantApiKey
}

Write-Host "[1/5] Checking ChromaDB collection '$CollectionName' at $ChromaUrl ..."
$collections = Invoke-RestMethod -Method Get -Uri "$ChromaUrl/api/v1/collections"
$targetCol = $collections | Where-Object { $_.name -eq $CollectionName } | Select-Object -First 1
if (-not $targetCol) {
    throw "ChromaDB collection '$CollectionName' not found at $ChromaUrl"
}
$chromaColId = $targetCol.id
$chromaGetUrl = "$ChromaUrl/api/v1/collections/$chromaColId/get"
$totalCount = [int](Invoke-RestMethod -Method Get -Uri "$ChromaUrl/api/v1/collections/$chromaColId/count")
Write-Host "      Found collection id=$chromaColId, total vectors=$totalCount"

if ($totalCount -eq 0) {
    Write-Host "Nothing to migrate (count=0)."
    exit 0
}

# Peek 1 item to detect vector dimension
$peekBody = '{"limit":1,"offset":0,"include":["embeddings","metadatas","documents"]}'
$peek = Read-ChromaBatch -Uri $chromaGetUrl -Body $peekBody
if (-not $peek.embeddings -or $peek.embeddings.Count -eq 0) {
    throw "Failed to read vector dimension from ChromaDB collection '$CollectionName'"
}
$vectorSize = $peek.embeddings[0].Count
Write-Host "      Detected vector dimension=$vectorSize"

Write-Host "[2/5] Preparing Qdrant collection '$CollectionName' at $QdrantUrl ..."
$collectionExists = $false
try {
    $null = Invoke-RestMethod -Method Get -Uri "$QdrantUrl/collections/$CollectionName" -Headers $qdrantHeaders
    $collectionExists = $true
    Write-Host "      Qdrant collection '$CollectionName' already exists."
}
catch {
    Write-Host "      Qdrant collection '$CollectionName' does not exist yet."
}

if (-not $DryRun) {
    if (-not $collectionExists) {
        $createPayload = @{
            vectors = @{
                size     = $vectorSize
                distance = "Cosine"
            }
        } | ConvertTo-Json -Depth 5
        $null = Invoke-RestMethod -Method Put -Uri "$QdrantUrl/collections/$CollectionName" `
            -Headers $qdrantHeaders -Body $createPayload
        Write-Host "      Created Qdrant collection '$CollectionName' (size=$vectorSize, distance=Cosine)."
    }

    Write-Host "[3/5] Ensuring keyword payload indexes (productId, fileName, kgProductId, kgNodeId) ..."
    foreach ($field in @("productId", "fileName", "kgProductId", "kgNodeId")) {
        $idxBody = @{
            field_name   = $field
            field_schema = "keyword"
        } | ConvertTo-Json -Compress
        $null = Invoke-RestMethod -Method Put -Uri "$QdrantUrl/collections/$CollectionName/index?wait=true" `
            -Headers $qdrantHeaders -Body $idxBody
    }
}
else {
    Write-Host "[3/5] DryRun enabled: skipping Qdrant collection/index creation."
}

Write-Host "[4/5] Migrating vectors in batches of $BatchSize ..."
$offset = 0
$migrated = 0
$kbChunks = 0
$kgNodes = 0
$otherItems = 0

while ($offset -lt $totalCount) {
    $getBody = @{
        limit   = $BatchSize
        offset  = $offset
        include = @("embeddings", "documents", "metadatas")
    } | ConvertTo-Json -Compress

    $batch = Read-ChromaBatch -Uri $chromaGetUrl -Body $getBody

    $ids = $batch.ids
    if (-not $ids -or $ids.Count -eq 0) {
        break
    }

    $points = New-Object System.Collections.Generic.List[object]
    for ($i = 0; $i -lt $ids.Count; $i++) {
        $rawId = [string]$ids[$i]
        $pointId = ConvertTo-DeterministicUuid $rawId
        $vector = $batch.embeddings[$i]
        $doc = if ($batch.documents -and $i -lt $batch.documents.Count) { $batch.documents[$i] } else { "" }
        $meta = if ($batch.metadatas -and $i -lt $batch.metadatas.Count) { $batch.metadatas[$i] } else { $null }

        $payload = @{}
        if ($null -ne $doc) {
            $payload[$PayloadTextKey] = [string]$doc
        }
        $isKg = $false
        $isKb = $false
        if ($null -ne $meta) {
            foreach ($prop in $meta.PSObject.Properties) {
                $val = $prop.Value
                if ($null -ne $val) {
                    $payload[$prop.Name] = [string]$val
                    if ($prop.Name -eq "kgNodeId" -or $prop.Name -eq "kgProductId") { $isKg = $true }
                    if ($prop.Name -eq "fileName" -or $prop.Name -eq "productId") { $isKb = $true }
                }
            }
        }
        if ($isKg) { $kgNodes++ } elseif ($isKb) { $kbChunks++ } else { $otherItems++ }

        $points.Add(@{
            id      = $pointId
            vector  = $vector
            payload = $payload
        })
    }

    if (-not $DryRun) {
        $upsertBody = @{ points = $points } | ConvertTo-Json -Depth 10 -Compress
        $utf8Bytes = [System.Text.Encoding]::UTF8.GetBytes($upsertBody)
        $null = Invoke-RestMethod -Method Put -Uri "$QdrantUrl/collections/$CollectionName/points?wait=true" `
            -Headers $qdrantHeaders -Body $utf8Bytes
    }

    $migrated += $ids.Count
    $offset += $ids.Count
    Write-Host ("      Progress: {0}/{1} (KB chunks={2}, KG nodes={3}, other={4})" -f $migrated, $totalCount, $kbChunks, $kgNodes, $otherItems)
}

Write-Host "[5/5] Verifying migration..."
if ($DryRun) {
    Write-Host "DryRun complete! Would migrate $migrated points (KB chunks=$kbChunks, KG nodes=$kgNodes, other=$otherItems)."
    exit 0
}

$qdrantInfo = Invoke-RestMethod -Method Get -Uri "$QdrantUrl/collections/$CollectionName" -Headers $qdrantHeaders
$qdrantCount = [int]$qdrantInfo.result.points_count
Write-Host "============================================================"
Write-Host "Migration finished!"
Write-Host "  ChromaDB count : $totalCount"
Write-Host "  Migrated total : $migrated (KB chunks=$kbChunks, KG nodes=$kgNodes, other=$otherItems)"
Write-Host "  Qdrant count   : $qdrantCount"
Write-Host "============================================================"
if ($qdrantCount -lt $totalCount) {
    Write-Warning "Qdrant point count ($qdrantCount) is less than ChromaDB count ($totalCount). Please inspect."
    exit 1
}
