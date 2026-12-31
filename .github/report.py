import json, os, sys, urllib.request
body = open(sys.argv[1], errors='replace').read()[:60000]
payload = json.dumps({'title': 'Import workflow error log', 'body': '```\n' + body + '\n```'}).encode()
req = urllib.request.Request(
    'https://api.github.com/repos/' + os.environ['GITHUB_REPOSITORY'] + '/issues',
    data=payload,
    headers={
        'Authorization': 'token ' + os.environ['GH_TOKEN'],
        'Accept': 'application/vnd.github+json',
        'Content-Type': 'application/json',
    },
)
try:
    urllib.request.urlopen(req)
except Exception as exc:
    print(exc)
