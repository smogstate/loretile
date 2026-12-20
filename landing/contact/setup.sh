#!/usr/bin/env bash
# The landing's contact form on AWS, made or brought up to date (safe to rerun):
#   - a private bucket loretile-contact: the messages (msgs/) and the day's mail counter
#   - SES: the domain loretile.com (DKIM records in its Route 53 zone) to send from,
#     and the one recipient (SES's sandbox mails only verified addresses —
#     that is all this needs: it never mails anyone else)
#   - the role the function runs as: that bucket, SendEmail, its own logs
#   - the function (index.mjs) — its counter written conditionally, so the daily
#     cap holds at any concurrency — and its URL (no auth;
#     CORS: loretile.com only) — written to landing/contact/url.txt, which
#     `make deploy-landing` puts into the page.
# Runs as an account admin (the default profile — `aws login`); the deploy user
# `loretile` reaches only the landing bucket. Afterwards `make deploy-contact`
# updates the code alone.
set -euo pipefail
cd "$(dirname "$0")"
AWS="aws ${AWS_PROFILE:+--profile $AWS_PROFILE}"
REGION=eu-central-1
FN=loretile-contact
BUCKET=loretile-contact
ROLE=loretile-contact-fn
DOMAIN=loretile.com
TO=denis@muraviev.me
ACCOUNT=$($AWS sts get-caller-identity --query Account --output text)
export AWS_DEFAULT_REGION=$REGION

echo "· bucket $BUCKET"
if ! $AWS s3api head-bucket --bucket $BUCKET 2>/dev/null; then
  $AWS s3api create-bucket --bucket $BUCKET --create-bucket-configuration LocationConstraint=$REGION >/dev/null
fi
$AWS s3api put-public-access-block --bucket $BUCKET \
  --public-access-block-configuration BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true

echo "· SES: send from $DOMAIN, to $TO"
$AWS sesv2 get-email-identity --email-identity $DOMAIN >/dev/null 2>&1 || $AWS sesv2 create-email-identity --email-identity $DOMAIN >/dev/null
ZONE=$($AWS route53 list-hosted-zones-by-name --dns-name $DOMAIN --query "HostedZones[?Name=='$DOMAIN.'].Id" --output text | sed 's|/hostedzone/||')
CHANGES=$($AWS sesv2 get-email-identity --email-identity $DOMAIN --query 'DkimAttributes.Tokens' --output text | tr '\t' '\n' | \
  awk -v d=$DOMAIN 'NF{printf "%s{\"Action\":\"UPSERT\",\"ResourceRecordSet\":{\"Name\":\"%s._domainkey.%s\",\"Type\":\"CNAME\",\"TTL\":1800,\"ResourceRecords\":[{\"Value\":\"%s.dkim.amazonses.com\"}]}}", (n++?",":""), $1, d, $1}')
$AWS route53 change-resource-record-sets --hosted-zone-id "$ZONE" --change-batch "{\"Changes\":[$CHANGES]}" >/dev/null
if ! $AWS sesv2 get-email-identity --email-identity $TO >/dev/null 2>&1; then
  $AWS sesv2 create-email-identity --email-identity $TO >/dev/null
  echo "  → a verification mail went to $TO: open its link once"
fi

echo "· role $ROLE"
if ! $AWS iam get-role --role-name $ROLE >/dev/null 2>&1; then
  $AWS iam create-role --role-name $ROLE --assume-role-policy-document \
    '{"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"lambda.amazonaws.com"},"Action":"sts:AssumeRole"}]}' >/dev/null
  sleep 10   # a new role is not yet assumable by Lambda
fi
$AWS iam put-role-policy --role-name $ROLE --policy-name contact --policy-document "{
  \"Version\":\"2012-10-17\",\"Statement\":[
   {\"Effect\":\"Allow\",\"Action\":[\"s3:GetObject\",\"s3:PutObject\"],\"Resource\":\"arn:aws:s3:::$BUCKET/*\"},
   {\"Effect\":\"Allow\",\"Action\":\"s3:ListBucket\",\"Resource\":\"arn:aws:s3:::$BUCKET\"},
   {\"Effect\":\"Allow\",\"Action\":\"ses:SendEmail\",\"Resource\":[\"arn:aws:ses:$REGION:$ACCOUNT:identity/$DOMAIN\",\"arn:aws:ses:$REGION:$ACCOUNT:identity/$TO\"]},
   {\"Effect\":\"Allow\",\"Action\":[\"logs:CreateLogGroup\",\"logs:CreateLogStream\",\"logs:PutLogEvents\"],\"Resource\":\"arn:aws:logs:$REGION:$ACCOUNT:*\"}]}"

echo "· function $FN"
rm -f /tmp/loretile-contact.zip && zip -qj /tmp/loretile-contact.zip index.mjs
if $AWS lambda get-function --function-name $FN >/dev/null 2>&1; then
  $AWS lambda update-function-code --function-name $FN --zip-file fileb:///tmp/loretile-contact.zip >/dev/null
else
  $AWS lambda create-function --function-name $FN --runtime nodejs22.x --handler index.handler \
    --role arn:aws:iam::$ACCOUNT:role/$ROLE --zip-file fileb:///tmp/loretile-contact.zip \
    --timeout 10 --memory-size 128 --environment "Variables={BUCKET=$BUCKET}" >/dev/null
  $AWS lambda wait function-active --function-name $FN
fi
CORS='{"AllowOrigins":["https://loretile.com"],"AllowMethods":["POST"],"AllowHeaders":["content-type"],"MaxAge":86400}'
if $AWS lambda get-function-url-config --function-name $FN >/dev/null 2>&1; then
  $AWS lambda update-function-url-config --function-name $FN --auth-type NONE --cors "$CORS" >/dev/null
else
  $AWS lambda create-function-url-config --function-name $FN --auth-type NONE --cors "$CORS" >/dev/null
fi
$AWS lambda add-permission --function-name $FN --statement-id url-public --action lambda:InvokeFunctionUrl \
  --principal '*' --function-url-auth-type NONE >/dev/null 2>&1 || true
$AWS lambda add-permission --function-name $FN --statement-id url-invoke --action lambda:InvokeFunction \
  --principal '*' --invoked-via-function-url >/dev/null 2>&1 || true
$AWS lambda get-function-url-config --function-name $FN --query FunctionUrl --output text > url.txt
echo "Contact form: $(cat url.txt) (in url.txt — commit it; make deploy-landing puts it into the page)"
