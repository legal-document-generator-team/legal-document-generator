@{
    RootModule = 'MmzProjectOperations.psm1'
    ModuleVersion = '1.0.0'
    GUID = '03be1bb1-b30b-4429-bb86-452658b09f25'
    PowerShellVersion = '5.1'
    FunctionsToExport = @('Get-MmzProjectStatus', 'Start-MmzProject', 'Restart-MmzProject',
        'Get-MmzReleaseReceipt', 'Publish-MmzTemplate')
    CmdletsToExport = @()
    VariablesToExport = @()
    AliasesToExport = @()
}
